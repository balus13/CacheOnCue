package io.github.balus13.cacheoncue.engine

import com.google.protobuf.InvalidProtocolBufferException
import com.google.protobuf.Message
import com.google.protobuf.util.JsonFormat
import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import io.github.balus13.cacheoncue.protocol.*
import io.grpc.*
import io.grpc.netty.shaded.io.grpc.netty.NettyServerBuilder
import io.grpc.stub.StreamObserver
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.YearMonth
import java.time.ZoneId
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

private const val MAX_BYTES = 1048576
private val authorization = Metadata.Key.of("authorization", Metadata.ASCII_STRING_MARSHALLER)

private class Access(token: String) : ServerInterceptor {
    private val expected = "Bearer $token".toByteArray()

    init {
        require(token.matches(Regex("[A-Za-z0-9._~-]{32,256}"))) { "Invalid engine token" }
    }

    fun allows(value: String?) =
        value != null && MessageDigest.isEqual(expected, value.toByteArray())

    override fun <ReqT, RespT> interceptCall(
        call: ServerCall<ReqT, RespT>,
        headers: Metadata,
        next: ServerCallHandler<ReqT, RespT>,
    ): ServerCall.Listener<ReqT> {
        if (allows(headers.get(authorization))) return next.startCall(call, headers)
        call.close(Status.UNAUTHENTICATED, Metadata())
        return object : ServerCall.Listener<ReqT>() {}
    }
}

private fun failure(error: Exception) =
    when (error) {
        is PlanConflict -> Status.FAILED_PRECONDITION
        is IllegalArgumentException,
        is DateTimeException,
        is InvalidProtocolBufferException -> Status.INVALID_ARGUMENT
        else -> Status.INTERNAL
    }

private class Rpc(private val engine: PredictionEngine) : PredictionGrpc.PredictionImplBase() {
    override fun plan(request: PlanRequest, observer: StreamObserver<PlanReply>) =
        send(observer) { engine.plan(request) }

    override fun claim(request: ClaimRequest, observer: StreamObserver<ClaimReply>) =
        send(observer) { engine.claim(request) }

    private fun <T> send(observer: StreamObserver<T>, action: () -> T) {
        if (Context.current().isCancelled) return
        val result =
            try {
                action()
            } catch (error: Exception) {
                observer.onError(failure(error).asRuntimeException())
                return
            }
        observer.onNext(result)
        observer.onCompleted()
    }
}

private class HttpApi(private val engine: PredictionEngine, private val access: Access) {
    fun handle(exchange: HttpExchange) =
        exchange.use { x ->
            if (!access.allows(x.requestHeaders.getFirst("Authorization"))) return@use x.error(401)
            if (x.requestMethod != "POST") return@use x.error(405)
            if (
                x.requestHeaders
                    .getFirst("Content-Type")
                    ?.substringBefore(';')
                    ?.trim()
                    ?.lowercase() != "application/json"
            )
                return@use x.error(415)
            val body = x.requestBody.readNBytes(MAX_BYTES + 1)
            if (body.size > MAX_BYTES) return@use x.error(413)
            val result: Message =
                try {
                    val json = body.decodeToString(throwOnInvalidSequence = true)
                    when (x.requestURI.rawPath) {
                        "/v1/plan" ->
                            engine.plan(
                                PlanRequest.newBuilder()
                                    .apply { JsonFormat.parser().merge(json, this) }
                                    .build()
                            )
                        "/v1/claim" ->
                            engine.claim(
                                ClaimRequest.newBuilder()
                                    .apply { JsonFormat.parser().merge(json, this) }
                                    .build()
                            )
                        else -> return@use x.error(404)
                    }
                } catch (error: Exception) {
                    return@use x.error(
                        when (failure(error).code) {
                            Status.Code.FAILED_PRECONDITION -> 409
                            Status.Code.INVALID_ARGUMENT -> 400
                            else ->
                                if (error is java.nio.charset.CharacterCodingException) 400 else 500
                        }
                    )
                }
            val bytes =
                JsonFormat.printer().omittingInsignificantWhitespace().print(result).toByteArray()
            x.responseHeaders.set("Content-Type", "application/json")
            x.responseHeaders.set("Cache-Control", "no-store")
            x.sendResponseHeaders(200, bytes.size.toLong())
            x.responseBody.write(bytes)
        }

    private fun HttpExchange.error(code: Int) = sendResponseHeaders(code, -1)
}

/** Both plaintext listeners are restricted to IPv4 loopback. Use synthetic identifiers. */
class EngineServer
private constructor(
    private val http: HttpServer,
    private val grpc: Server,
    private val workers: ThreadPoolExecutor,
) : AutoCloseable {
    val httpPort: Int
        get() = http.address.port

    val grpcPort: Int
        get() = grpc.port

    fun awaitTermination() {
        grpc.awaitTermination()
    }

    override fun close() {
        http.stop(0)
        grpc.shutdownNow()
        workers.shutdownNow()
    }

    companion object {
        @JvmStatic
        fun start(
            engine: PredictionEngine,
            token: String,
            httpPort: Int,
            grpcPort: Int,
        ): EngineServer {
            val access = Access(token)
            val workers =
                ThreadPoolExecutor(
                    4,
                    4,
                    0,
                    TimeUnit.SECONDS,
                    ArrayBlockingQueue(64),
                    ThreadPoolExecutor.CallerRunsPolicy(),
                )
            val http = HttpServer.create()
            val rpc =
                NettyServerBuilder.forAddress(InetSocketAddress("127.0.0.1", grpcPort))
                    .maxInboundMessageSize(MAX_BYTES)
                    .maxConcurrentCallsPerConnection(32)
                    .addService(ServerInterceptors.intercept(Rpc(engine), access))
                    .build()
            try {
                http.executor = workers
                http.createContext("/", HttpApi(engine, access)::handle)
                http.bind(InetSocketAddress("127.0.0.1", httpPort), 64)
                http.start()
                rpc.start()
                return EngineServer(http, rpc, workers)
            } catch (error: Exception) {
                http.stop(0)
                workers.shutdownNow()
                rpc.shutdownNow()
                throw error
            }
        }
    }
}

fun main(args: Array<String>) {
    require(args.size == 9) {
        "Expected domain source YYYY-MM zone total hourly extraBasisPoints httpPort grpcPort"
    }
    val config =
        EngineConfig(
            args[0],
            args[1],
            YearMonth.parse(args[2]),
            ZoneId.of(args[3]),
            args[4].toInt(),
            args[5].toInt(),
            args[6].toInt(),
        )
    val token = requireNotNull(System.getenv("CACHEONCUE_TOKEN")) { "Missing CACHEONCUE_TOKEN" }
    val server =
        EngineServer.start(PredictionEngine(config), token, args[7].toInt(), args[8].toInt())
    Runtime.getRuntime().addShutdownHook(Thread { server.close() })
    println("CacheOnCue ready on 127.0.0.1 HTTP ${server.httpPort} gRPC ${server.grpcPort}")
    server.awaitTermination()
}
