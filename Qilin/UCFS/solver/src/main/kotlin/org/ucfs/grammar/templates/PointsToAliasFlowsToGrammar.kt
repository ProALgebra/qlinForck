package org.ucfs.grammar.templates

import org.ucfs.grammar.combinator.Grammar
import org.ucfs.grammar.combinator.regexp.Regexp
import org.ucfs.grammar.combinator.regexp.many
import org.ucfs.grammar.combinator.regexp.or
import org.ucfs.grammar.combinator.regexp.times
import org.ucfs.rsm.symbol.Term

/**
 * Parameterized grammar generator for the template:
 *
 * PointsTo -> ( assign | load_f Alias store_f )* alloc
 * Alias    -> PointsTo FlowsTo
 * FlowsTo  -> alloc ( assign | store_f Alias load_f )*
 *            for all f in [fields]
 */
open class PointsToAliasFlowsToGrammar(
    fields: Iterable<String>,
    symbols: Symbols = Symbols(),
) : Grammar() {
    data class Symbols(
        val pointsTo: String = "PointsTo",
        val alias: String = "Alias",
        val flowsTo: String = "FlowsTo",
        val assign: String = "assign",
        val alloc: String = "alloc",
        val load: (String) -> String = { f -> "load_$f" },
        val store: (String) -> String = { f -> "store_$f" },
    )

    val PointsTo = nt(symbols.pointsTo).asStart()
    val Alias = nt(symbols.alias)
    val FlowsTo = nt(symbols.flowsTo)

    private val assignT = Term(symbols.assign)
    private val allocT = Term(symbols.alloc)

    init {
        val fieldsList = fields.toList()
        val pointsToStep =
            alternatives(
                listOf(assignT) +
                    fieldsList.map { f -> Term(symbols.load(f)) * Alias * Term(symbols.store(f)) }
            )

        val flowsToStep =
            alternatives(
                listOf(assignT) +
                    fieldsList.map { f -> Term(symbols.store(f)) * Alias * Term(symbols.load(f)) }
            )

        PointsTo /= many(pointsToStep) * allocT
        Alias /= PointsTo * FlowsTo
        FlowsTo /= allocT * many(flowsToStep)
    }

    private fun alternatives(parts: List<Regexp>): Regexp {
        require(parts.isNotEmpty()) { "Alternative must contain at least one part" }
        return parts.drop(1).fold(parts[0]) { acc, next -> acc or next }
    }
}
