package grammars_example

import org.junit.jupiter.api.Test
import org.ucfs.grammar.templates.PointsToAliasFlowsToGrammar
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.Term
import kotlin.test.assertTrue

class PointsToAliasFlowsToGrammarTest {
    @Test
    fun buildsRsmAndContainsAllExpectedTerminals() {
        val grammar = PointsToAliasFlowsToGrammar(fields = listOf("f", "g"))

        val terminals = collectTerminalStrings(grammar)

        assertTrue("assign" in terminals)
        assertTrue("alloc" in terminals)
        assertTrue("load_f" in terminals)
        assertTrue("store_f" in terminals)
        assertTrue("load_g" in terminals)
        assertTrue("store_g" in terminals)
    }

    private fun collectTerminalStrings(grammar: PointsToAliasFlowsToGrammar): Set<String> {
        // Force RSM construction (it is lazy) before accessing Nonterminal.startState.
        grammar.rsm

        val visited = HashSet<RsmState>()
        val queue = ArrayDeque<RsmState>()
        val terminals = HashSet<String>()

        grammar.nonTerms.forEach { queue.add(it.nonterm.startState) }

        while (queue.isNotEmpty()) {
            val state = queue.removeFirst()
            if (!visited.add(state)) continue

            for (edge in state.outgoingEdges) {
                val symbol = edge.symbol
                if (symbol is Term<*>) {
                    terminals.add(symbol.value.toString())
                }
                queue.add(edge.destinationState)
            }
        }
        return terminals
    }
}
