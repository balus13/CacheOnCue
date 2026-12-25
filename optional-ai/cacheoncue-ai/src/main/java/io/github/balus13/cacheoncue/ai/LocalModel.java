package io.github.balus13.cacheoncue.ai;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

/** Pure Java reader for numeric binary classifiers from the companion trainer. */
public final class LocalModel {
    private LocalModel() {}

    private record Tree(int[] indices, float[] thresholds, double[] leaves) {
        double predict(float[] row) {
            int leaf = 0;
            for (int j = 0; j < indices.length; j++)
                if (row[indices[j]] > thresholds[j]) leaf |= 1 << j;
            return leaves[leaf];
        }
    }

    private record Node(int feature, double value, Node left, Node right) {
        static Node read(Scanner in, int depth) {
            if (depth > 16) throw new IllegalArgumentException("Depth limit");
            int i = in.nextInt();
            double v = number(in);
            if (i == -1) return new Node(i, v, null, null);
            return new Node(Objects.checkIndex(i, 10), v, read(in, depth + 1), read(in, depth + 1));
        }

        double predict(float[] row) {
            Node n = this;
            while (n.feature >= 0) n = row[n.feature] <= n.value ? n.left : n.right;
            return n.value;
        }
    }

    private static double number(Scanner s) {
        double v = s.nextDouble();
        if (!Double.isFinite(v)) throw new IllegalArgumentException();
        return v;
    }

    private static double sigmoid(double x) {
        return 1 / (1 + Math.exp(-x));
    }

    public static Forecast.Model load(Path path) throws IOException {
        if (Files.size(path) > 4194304) throw new IOException("Model size limit");
        try (var in = new Scanner(path).useLocale(Locale.ROOT)) {
            Forecast.Model model;
            int expected = 10;
            if (in.hasNext("CUE2")) {
                in.next();
                int count = in.nextInt();
                if (count < 1 || count > 1024) throw new IllegalArgumentException();
                var trees = new Node[count];
                for (int j = 0; j < count; j++) trees[j] = Node.read(in, 0);
                model =
                        row -> {
                            double sum = 0;
                            for (var tree : trees) sum += tree.predict(row);
                            return sigmoid(sum);
                        };
            } else if (in.hasNext("CUE1|CUE15")) {
                int width = in.next().equals("CUE15") ? 15 : 10;
                expected = width;
                double scale = number(in), bias = number(in);
                int count = in.nextInt();
                if (count < 1 || count > 1024) throw new IllegalArgumentException();
                var trees = new Tree[count];
                for (int i = 0; i < count; i++) {
                    int d = in.nextInt();
                    if (d < 0 || d > 12) throw new IllegalArgumentException();
                    var t = new Tree(new int[d], new float[d], new double[1 << d]);
                    for (int j = 0; j < d; j++) {
                        t.indices[j] = Objects.checkIndex(in.nextInt(), width);
                        t.thresholds[j] = (float) number(in);
                        if (!Float.isFinite(t.thresholds[j])) throw new IllegalArgumentException();
                    }
                    for (int j = 0; j < t.leaves.length; j++) t.leaves[j] = number(in);
                    trees[i] = t;
                }
                model =
                        row -> {
                            double sum = 0;
                            for (var tree : trees) sum += tree.predict(row);
                            return sigmoid(scale * sum + bias);
                        };
            } else {
                double bias = number(in);
                double[] weights = new double[10];
                for (int i = 0; i < 10; i++) weights[i] = number(in);
                model =
                        row -> {
                            double sum = bias;
                            for (int j = 0; j < 10; j++) sum += weights[j] * row[j];
                            return sigmoid(sum);
                        };
            }
            if (in.hasNext()) throw new IllegalArgumentException("Unexpected model data");
            final int features = expected;
            return row -> {
                if (row == null || row.length != features)
                    throw new IllegalArgumentException("Feature schema");
                for (float value : row)
                    if (!Float.isFinite(value))
                        throw new IllegalArgumentException("Non-finite feature");
                return model.score(row);
            };
        }
    }
}
