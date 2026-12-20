# Release candidate

The project repository is https://github.com/balus13/CacheOnCue. The first public version and release date are pending. The source tree uses the CacheOnCue name, JVM 17 bytecode and the Apache 2.0 license. It includes sample adapters and synthetic research fixtures.

Verify SHA-256 pins and run the README commands from a fresh extraction. Compare the module hashes in verification/ on both JVMs. Inspect LICENSE and NOTICE in each JAR. Confirm the private reporting channel and review third-party component terms before distributing binaries. Publish source only unless redistributing dependencies has been reviewed separately.

The supplied workflow runs checks only. It has no release job or publishing credentials.

## Reproducible JARs

Kotlin can write different ZIP timestamp fields for identical classes in different time zones. The packaging step sorts entries with the manifest first, fixes timestamps and permissions, and stores each entry without compression. This increases archive size. All seven JARs include LICENSE and NOTICE. The verification scripts compare the packaged bytes against the SHA-256 files in verification/.

When updating reference hashes, compare the unpacked entries and run the suite in two time zones. Investigate any changes to class files before accepting new hashes.
