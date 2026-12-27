import io.github.balus13.cacheoncue.ai.Forecast;
import io.github.balus13.cacheoncue.ai.OnnxModel;
import java.nio.file.Files;
import java.nio.file.Path;

final class OnnxCheck {
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        for (String name : new String[] {"lr", "cat"}) {
            try (var model = new OnnxModel(dir.resolve(name + ".onnx"), 2)) {
                var fixture = Files.readAllLines(dir.resolve(name + ".check"));
                if (fixture.size() != 512) throw new AssertionError("Incomplete fixture");
                float[][] rows = new float[fixture.size()][];
                double[] expected = new double[fixture.size()];
                for (int i = 0; i < rows.length; i++) {
                    String[] p = fixture.get(i).split(",");
                    rows[i] =
                            Forecast.window(
                                            Integer.parseInt(p[0]),
                                            Integer.parseInt(p[1]),
                                            Integer.parseInt(p[2]),
                                            31,
                                            Integer.parseInt(p[3]),
                                            p[4].equals("1"))
                                    .features();
                    expected[i] = Double.parseDouble(p[5]);
                }
                float[] scores = model.batch(rows);
                double error = 0;
                for (int i = 0; i < scores.length; i++) {
                    error = Math.max(error, Math.abs(scores[i] - expected[i]));
                }
                if (!(error < 0.0001)) throw new AssertionError("Score mismatch " + error);
                System.out.println(
                        "PASS ONNX " + name + " rows=" + scores.length + " max=" + error);
            }
        }
    }
}
