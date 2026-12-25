package io.github.balus13.cacheoncue.ai;

import ai.onnxruntime.*;

import java.nio.file.Path;
import java.util.Map;

/** Trusted local binary classifiers exported by the training module. */
public final class OnnxModel implements Forecast.Model, AutoCloseable {
    private final OrtEnvironment env = OrtEnvironment.getEnvironment();
    private final OrtSession session;
    private final String input;

    public OnnxModel(Path path, int threads) throws OrtException {
        if (threads < 1 || threads > 32) throw new IllegalArgumentException();
        try (var opts = new OrtSession.SessionOptions()) {
            opts.setInterOpNumThreads(1);
            opts.setIntraOpNumThreads(threads);
            session = env.createSession(path.toString(), opts);
        }
        if (session.getNumInputs() != 1 || session.getNumOutputs() != 2) {
            session.close();
            throw new IllegalArgumentException("Expected binary classifier");
        }
        input = session.getInputNames().iterator().next();
    }

    public synchronized float[] batch(float[][] rows) throws OrtException {
        if (rows.length == 0 || rows.length > 8192) throw new IllegalArgumentException();
        for (float[] row : rows) {
            if (row.length != 10) throw new IllegalArgumentException();
            for (float v : row) if (!Float.isFinite(v)) throw new IllegalArgumentException();
        }
        try (var tensor = OnnxTensor.createTensor(env, rows);
                var result = session.run(Map.of(input, tensor))) {
            float[][] matrix = (float[][]) result.get(1).getValue();
            if (matrix.length != rows.length) throw new IllegalStateException();
            float[] scores = new float[rows.length];
            for (int i = 0; i < rows.length; i++) {
                if (matrix[i].length != 2 || !(matrix[i][1] >= 0 && matrix[i][1] <= 1))
                    throw new IllegalStateException("Invalid probability");
                scores[i] = matrix[i][1];
            }
            return scores;
        }
    }

    public double score(float[] row) throws OrtException {
        return batch(new float[][] {row})[0];
    }

    public synchronized void close() throws OrtException {
        session.close();
    }
}
