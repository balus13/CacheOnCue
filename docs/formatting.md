# Formatting CacheOnCue

Run both checks from a Git checkout with a clean index. Stage new files so
the cross-language check includes them. Use JDK 21, Bash 4.4 or later,
Python with venv and pip, Node with npm, Go and the .NET SDK. On macOS
use a recent Bash for both shell scripts. The installer downloads tools
into a temporary directory and removes it on exit.

```bash
bash gradlew -p quality spotlessCheck detekt
bash scripts/format_ci.sh
```

| Files | Formatter and scope |
| --- | --- |
| Java | Spotless with google-java-format 1.25.2, AOSP style |
| Kotlin | Spotless with ktfmt 0.54, Kotlin language style |
| Python and notebook code | Ruff format, isolated settings |
| JavaScript, TypeScript and HTML | Prettier defaults without local settings |
| Go | gofmt |
| C# | dotnet format whitespace |
| Shell scripts with a .sh suffix | shfmt with four spaces |
| C++ and Protobuf | clang-format, Google style |

[Spotless](../quality/build.gradle) stages Java and Kotlin files under
`quality/build/runtime`. This covers tests, samples and the optional bridge.
Detekt targets a narrower set of runtime sources. To fix a JVM violation,
run `bash gradlew -p quality spotlessApply`, inspect the corresponding file
in the staging tree and copy the reviewed changes back to its source path.
Recheck from a clean staging tree. Standalone Java tools can sort imports
differently.

[Tool pins](../scripts/format_ci.sh) and [check arguments](../scripts/check_format.sh)
define the other checks. If the tools are already installed, run
`bash scripts/check_format.sh` directly. Use each formatter on the listed
paths and inspect the diff. Preserve executable bits, examples, notebook
outputs and generated metadata. Never update an SDK fingerprint just to
clear a failure. Check the contract and run `bash study/parity.sh`.

EditorConfig supplies editor defaults. The automated checks do not
reformat Gradle Groovy, configuration, Helm templates, wrappers, generated
locks, Markdown or benchmark data. Review those changes separately.
