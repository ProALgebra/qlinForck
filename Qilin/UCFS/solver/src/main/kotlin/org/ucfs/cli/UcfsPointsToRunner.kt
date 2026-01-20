package org.ucfs.cli

import org.ucfs.grammar.templates.PointsToAliasFlowsToGrammar
import org.ucfs.input.DotParser
import org.ucfs.input.InputGraph
import org.ucfs.input.TerminalInputLabel
import org.ucfs.parser.Gll
import java.io.File

/**
 * Minimal CLI runner for the PointsTo/Alias/FlowsTo grammar template.
 *
 * Expected DOT format: compatible with org.ucfs.input.utils.dot.GraphFromDotVisitor
 * (i.e., `start -> v` for start vertices; edges use `[label = \"...\"]`).
 *
 * Output format: TSV lines `from<TAB>to` (no header), one pair per derived start nonterminal match.
 */
object UcfsPointsToRunner {
    @JvmStatic
    fun main(args: Array<String>) {
        val params = parseArgs(args.toList())
        val inputPath = params["input"] ?: error("Missing --input <path>")
        val outPath = params["out"] ?: error("Missing --out <path>")
        val outDotPath = params["outDot"]

        val graph = DotParser().parseDotFile(inputPath)
        val fields = collectFields(graph).sorted()

        val grammar = PointsToAliasFlowsToGrammar(fields = fields)
        val sppf = Gll.gll(grammar.rsm, graph).parse()

        val pairs =
            sppf.mapNotNull { it.inputRange }
                .map { it.from to it.to }
                .distinct()
                .sortedWith(compareBy({ it.first }, { it.second }))

        val lines = pairs.joinToString(separator = "\n", postfix = "\n") { (from, to) -> "$from\t$to" }

        File(outPath).apply { parentFile?.mkdirs() }.writeText(lines)

        if (outDotPath != null) {
            File(outDotPath).apply { parentFile?.mkdirs() }
                .writeText(buildResultDot(pairs, graph.getInputStartVertices()))
        }
    }

    private fun parseArgs(args: List<String>): Map<String, String> {
        val out = HashMap<String, String>()
        var i = 0
        while (i < args.size) {
            when (val a = args[i]) {
                "--input" -> {
                    out["input"] = args.getOrNull(i + 1) ?: error("Missing value for --input")
                    i += 2
                }

                "--out" -> {
                    out["out"] = args.getOrNull(i + 1) ?: error("Missing value for --out")
                    i += 2
                }

                "--out-dot" -> {
                    out["outDot"] = args.getOrNull(i + 1) ?: error("Missing value for --out-dot")
                    i += 2
                }

                else -> error("Unknown argument: $a")
            }
        }
        return out
    }

    private fun collectFields(graph: InputGraph<Int, TerminalInputLabel>): Set<String> {
        val fields = HashSet<String>()
        for (edges in graph.edges.values) {
            for (e in edges) {
                val label = e.label.terminal.toString()
                when {
                    label.startsWith("load_") -> fields.add(label.removePrefix("load_"))
                    label.startsWith("store_") -> fields.add(label.removePrefix("store_"))
                }
            }
        }
        return fields
    }

    private fun buildResultDot(pairs: List<Pair<Int, Int>>, startVertices: Iterable<Int>): String {
        val starts = startVertices.toList().distinct().sorted()
        val sb = StringBuilder()
        sb.appendLine("digraph PointsToResult {")
        for (v in starts) {
            sb.appendLine("    start -> $v;")
        }
        for ((from, to) in pairs) {
            sb.appendLine("    $from -> $to [label = \"points_to\"];")
        }
        sb.appendLine("}")
        return sb.toString()
    }
}
