package driver;

import qilin.CoreConfig;
import qilin.core.PTA;
import qilin.core.pag.AllocNode;
import qilin.core.pag.VarNode;
import qilin.core.sets.PointsToSet;
import qilin.core.ucfs.UcfsConstraintsExporter;
import qilin.pta.PTAConfig;
import qilin.util.PTAUtils;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;


public final class UcfsPoC {
    private static final String FLAG_UCFS_DIR = "--ucfs-dir=";
    private static final String FLAG_UCFS_NO_BUILD = "--ucfs-no-build";
    private static final String FLAG_UCFS_PTS_DOT = "--ucfs-pts-dot";
    private static final String FLAG_UCFS_NO_PTS_DOT = "--ucfs-no-pts-dot";
    private static final String FLAG_MAX_PRINT = "--max-print=";
    private static final String FLAG_OUT_DIR = "--out-dir=";

    public static void main(String[] args) throws Exception {
        final long totalStartNanos = System.nanoTime();

        PTAConfig.v(); // ensure CoreConfig is initialized

        String ucfsDir = "UCFS";
        boolean ucfsNoBuild = false;
        boolean writeUcfsPtsDot = true;
        int maxPrint = 25;
        Path outDir = null;
        List<String> ptaArgs = new ArrayList<>();

        for (String arg : args) {
            if (arg.startsWith(FLAG_UCFS_DIR)) {
                ucfsDir = arg.substring(FLAG_UCFS_DIR.length());
            } else if (arg.equals(FLAG_UCFS_NO_BUILD)) {
                ucfsNoBuild = true;
            } else if (arg.equals(FLAG_UCFS_PTS_DOT)) {
                writeUcfsPtsDot = true;
            } else if (arg.equals(FLAG_UCFS_NO_PTS_DOT)) {
                writeUcfsPtsDot = false;
            } else if (arg.startsWith(FLAG_MAX_PRINT)) {
                maxPrint = Integer.parseInt(arg.substring(FLAG_MAX_PRINT.length()));
            } else if (arg.startsWith(FLAG_OUT_DIR)) {
                outDir = Path.of(arg.substring(FLAG_OUT_DIR.length())).toAbsolutePath();
            } else {
                ptaArgs.add(arg);
            }
        }

        final long qilinStartNanos = System.nanoTime();
        PTA pta = Main.run(ptaArgs.toArray(new String[0]));
        final long qilinEndNanos = System.nanoTime();

        if (outDir == null) {
            outDir = Path.of(CoreConfig.v().getOutConfig().outDir).resolve("ucfs_poc");
        }
        Files.createDirectories(outDir);

        Path dotPath = outDir.resolve("constraints.dot").toAbsolutePath();
        Path nodeMapPath = outDir.resolve("node_map.tsv").toAbsolutePath();
        Path fieldMapPath = outDir.resolve("field_map.tsv").toAbsolutePath();
        Path ucfsPtsPath = outDir.resolve("ucfs_points_to.tsv").toAbsolutePath();
        Path ucfsPtsDotPath = writeUcfsPtsDot ? outDir.resolve("ucfs_points_to.dot").toAbsolutePath() : null;
        Path qilinPtsPath = outDir.resolve("qilin_points_to.tsv").toAbsolutePath();
        Path diffMissingPath = outDir.resolve("diff_missing.tsv").toAbsolutePath();
        Path diffExtraPath = outDir.resolve("diff_extra.tsv").toAbsolutePath();
        Path summaryPath = outDir.resolve("summary.txt").toAbsolutePath();
        Path ucfsLogPath = outDir.resolve("ucfs_run.log").toAbsolutePath();

        final long exportStartNanos = System.nanoTime();
        UcfsConstraintsExporter.ExportResult export =
                UcfsConstraintsExporter.export(pta, dotPath, nodeMapPath, fieldMapPath);
        final long exportEndNanos = System.nanoTime();

        final long ucfsStartNanos = System.nanoTime();
        runUcfs(ucfsDir, dotPath, ucfsPtsPath, ucfsPtsDotPath, ucfsLogPath, ucfsNoBuild);
        final long ucfsEndNanos = System.nanoTime();

        Set<Long> actual = readPairs(ucfsPtsPath, export.idToVar().keySet(), export.idToHeap().keySet());
        actual = filterPairsByType(actual, export);
        Set<Long> expected = computeExpectedPairs(pta, export);

        writePairs(qilinPtsPath, expected);

        Set<Long> missing = new HashSet<>(expected);
        missing.removeAll(actual);
        Set<Long> extra = new HashSet<>(actual);
        extra.removeAll(expected);

        writePairsWithDetails(diffMissingPath, missing, export);
        writePairsWithDetails(diffExtraPath, extra, export);

        final long totalEndNanos = System.nanoTime();

        String summary = buildSummary(ptaArgs, dotPath, nodeMapPath, fieldMapPath, ucfsPtsPath, qilinPtsPath,
                diffMissingPath, diffExtraPath, ucfsLogPath, ucfsPtsDotPath,
                expected.size(), actual.size(), missing.size(), extra.size(),
                missing, extra, export, maxPrint,
                (qilinEndNanos - qilinStartNanos),
                (exportEndNanos - exportStartNanos),
                (ucfsEndNanos - ucfsStartNanos),
                (totalEndNanos - totalStartNanos));

        Files.writeString(summaryPath, summary, StandardCharsets.UTF_8);

        System.out.println(summary);
        System.out.println("Summary written to: " + summaryPath);
    }

    private static void runUcfs(
            String ucfsDir,
            Path dotPath,
            Path outPath,
            Path outDotPathOrNull,
            Path logPath,
            boolean noBuild
    )
            throws IOException, InterruptedException {
        File dir = new File(ucfsDir);
        if (!dir.isDirectory()) {
            throw new IOException("UCFS dir not found: " + dir.getAbsolutePath());
        }

        List<String> cmd = new ArrayList<>();
        cmd.add("./gradlew");
        if (!noBuild) {
            cmd.add(":solver:run");
        } else {
            // still uses Gradle, but tries to skip compilation steps when possible
            cmd.add(":solver:run");
        }
        StringBuilder args = new StringBuilder();
        args.append("--input ").append(dotPath.toAbsolutePath());
        args.append(" --out ").append(outPath.toAbsolutePath());
        if (outDotPathOrNull != null) {
            args.append(" --out-dot ").append(outDotPathOrNull.toAbsolutePath());
        }
        cmd.add("--args=" + args);

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(dir);
        pb.redirectErrorStream(true);
        pb.redirectOutput(logPath.toFile());

        int code = pb.start().waitFor();
        if (code != 0) {
            String tail = tailFile(logPath, 50);
            throw new IOException("UCFS run failed (exit=" + code + "). Log: " + logPath + "\n--- tail ---\n" + tail);
        }
    }

    private static Set<Long> computeExpectedPairs(PTA pta, UcfsConstraintsExporter.ExportResult export) {
        Set<Long> expected = new HashSet<>();
        for (Map.Entry<VarNode, Integer> e : export.varToId().entrySet()) {
            VarNode var = e.getKey();
            int varId = e.getValue();
            PointsToSet pts = pta.reachingObjects(var);
            for (Iterator<AllocNode> it = pts.iterator(); it.hasNext(); ) {
                AllocNode heap = it.next();
                Integer heapId = export.heapToId().get(heap);
                if (heapId == null) {
                    continue;
                }
                expected.add(pair(varId, heapId));
            }
        }
        return expected;
    }

    private static Set<Long> filterPairsByType(Set<Long> pairs, UcfsConstraintsExporter.ExportResult export) {
        Set<Long> out = new HashSet<>(pairs.size());
        for (long p : pairs) {
            int vId = left(p);
            int hId = right(p);
            VarNode v = export.idToVar().get(vId);
            AllocNode h = export.idToHeap().get(hId);
            if (v == null || h == null) {
                continue;
            }
            if (PTAUtils.castNeverFails(h.getType(), v.getType())) {
                out.add(p);
            }
        }
        return out;
    }

    private static Set<Long> readPairs(Path path, Set<Integer> varIds, Set<Integer> heapIds) throws IOException {
        Set<Long> out = new HashSet<>();
        try (BufferedReader in = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = in.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) {
                    continue;
                }
                String[] parts = line.split("\\s+");
                if (parts.length < 2) {
                    continue;
                }
                int from = Integer.parseInt(parts[0]);
                int to = Integer.parseInt(parts[1]);
                if (!varIds.contains(from) || !heapIds.contains(to)) {
                    continue;
                }
                out.add(pair(from, to));
            }
        }
        return out;
    }

    private static void writePairs(Path path, Set<Long> pairs) throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            out.write("# var_id\theap_id\n");
            List<Long> sorted = pairs.stream().sorted().toList();
            for (long p : sorted) {
                out.write(Integer.toString(left(p)));
                out.write('\t');
                out.write(Integer.toString(right(p)));
                out.write('\n');
            }
        }
    }

    private static void writePairsWithDetails(Path path, Set<Long> pairs, UcfsConstraintsExporter.ExportResult export)
            throws IOException {
        try (BufferedWriter out = Files.newBufferedWriter(path, StandardCharsets.UTF_8)) {
            out.write("# var_id\theap_id\tvar_ir\theap_ir\n");
            List<Long> sorted = pairs.stream().sorted().toList();
            for (long p : sorted) {
                int vId = left(p);
                int hId = right(p);
                VarNode v = export.idToVar().get(vId);
                AllocNode h = export.idToHeap().get(hId);
                out.write(Integer.toString(vId));
                out.write('\t');
                out.write(Integer.toString(hId));
                out.write('\t');
                out.write(escapeTsv(Objects.toString(v == null ? null : v.getVariable())));
                out.write('\t');
                out.write(escapeTsv(Objects.toString(h == null ? null : h.getNewExpr())));
                out.write('\n');
            }
        }
    }

    private static String buildSummary(
            List<String> ptaArgs,
            Path dotPath,
            Path nodeMapPath,
            Path fieldMapPath,
            Path ucfsPtsPath,
            Path qilinPtsPath,
            Path diffMissingPath,
            Path diffExtraPath,
            Path ucfsLogPath,
            Path ucfsPtsDotPath,
            int expectedCount,
            int actualCount,
            int missingCount,
            int extraCount,
            Set<Long> missing,
            Set<Long> extra,
            UcfsConstraintsExporter.ExportResult export,
            int maxPrint,
            long qilinNanos,
            long exportNanos,
            long ucfsNanos,
            long totalNanos
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("=== UCFS PoC (Qilin vs UCFS PointsTo) ===\n");
        sb.append("PTA args: ").append(String.join(" ", ptaArgs)).append('\n');
        sb.append("DOT: ").append(dotPath).append('\n');
        sb.append("Node map: ").append(nodeMapPath).append('\n');
        sb.append("Field map: ").append(fieldMapPath).append('\n');
        sb.append("UCFS points-to: ").append(ucfsPtsPath).append('\n');
        sb.append("UCFS points-to graph: ").append(ucfsPtsDotPath == null ? "<disabled>" : ucfsPtsDotPath).append('\n');
        sb.append("Qilin points-to: ").append(qilinPtsPath).append('\n');
        sb.append("Missing (Qilin \\ UCFS): ").append(diffMissingPath).append('\n');
        sb.append("Extra (UCFS \\ Qilin): ").append(diffExtraPath).append('\n');
        sb.append("UCFS log: ").append(ucfsLogPath).append('\n');
        sb.append('\n');
        sb.append("Counts:\n");
        sb.append("  Qilin pairs: ").append(expectedCount).append('\n');
        sb.append("  UCFS pairs:  ").append(actualCount).append('\n');
        sb.append("  Missing:     ").append(missingCount).append('\n');
        sb.append("  Extra:       ").append(extraCount).append('\n');

        sb.append('\n');
        sb.append("Timing (sec):\n");
        sb.append("  Qilin (Main.run): ").append(formatSeconds(qilinNanos)).append('\n');
        sb.append("  DOT export:       ").append(formatSeconds(exportNanos)).append('\n');
        sb.append("  UCFS (Gradle):    ").append(formatSeconds(ucfsNanos)).append('\n');
        sb.append("  Total driver:     ").append(formatSeconds(totalNanos)).append('\n');
        if (qilinNanos > 0) {
            double ratio = (double) ucfsNanos / (double) qilinNanos;
            sb.append("  UCFS/Qilin:       ").append(String.format(Locale.ROOT, "%.2fx", ratio)).append('\n');
        }

        if (!missing.isEmpty()) {
            sb.append('\n').append("Sample missing (var -> heap):\n");
            sb.append(samplePairs(missing, export, maxPrint));
        }
        if (!extra.isEmpty()) {
            sb.append('\n').append("Sample extra (var -> heap):\n");
            sb.append(samplePairs(extra, export, maxPrint));
        }

        return sb.toString();
    }

    private static String samplePairs(Set<Long> pairs, UcfsConstraintsExporter.ExportResult export, int maxPrint) {
        List<Long> sorted = pairs.stream().sorted().limit(maxPrint).toList();
        return sorted.stream()
                .map(p -> describePair(p, export))
                .collect(Collectors.joining("\n", "", "\n"));
    }

    private static String describePair(long p, UcfsConstraintsExporter.ExportResult export) {
        int vId = left(p);
        int hId = right(p);
        VarNode v = export.idToVar().get(vId);
        AllocNode h = export.idToHeap().get(hId);
        String vStr = v == null ? "var#" + vId : Objects.toString(v.getVariable());
        String hStr = h == null ? "heap#" + hId : Objects.toString(h.getNewExpr());
        return vId + " -> " + hId + "    " + vStr + "  =>  " + hStr;
    }

    private static long pair(int left, int right) {
        return ((long) left << 32) | (right & 0xffffffffL);
    }

    private static int left(long pair) {
        return (int) (pair >> 32);
    }

    private static int right(long pair) {
        return (int) pair;
    }

    private static String escapeTsv(String s) {
        return s.replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r");
    }

    private static String formatSeconds(long nanos) {
        return String.format(Locale.ROOT, "%.3f", nanos / 1_000_000_000.0);
    }

    private static String tailFile(Path path, int maxLines) {
        try {
            List<String> lines = Files.readAllLines(path, StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - maxLines);
            return String.join("\n", lines.subList(from, lines.size()));
        } catch (IOException e) {
            return "<failed to read log tail: " + e + ">";
        }
    }
}
