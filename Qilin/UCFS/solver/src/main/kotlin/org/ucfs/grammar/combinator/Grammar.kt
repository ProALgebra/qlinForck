package org.ucfs.grammar.combinator

import org.ucfs.grammar.combinator.regexp.Nt
import org.ucfs.grammar.combinator.regexp.Regexp
import org.ucfs.incrementalDfs
import org.ucfs.rsm.RsmState
import org.ucfs.rsm.symbol.ITerminal
import org.ucfs.rsm.symbol.Nonterminal


open class Grammar {
    val nonTerms = ArrayList<Nt>()

    private lateinit var startNt: Nt
    private lateinit var fictitiousStartNt: Nt

    private var _rsm: RsmState? = null
    val rsm: RsmState
        get() {
            if (_rsm == null) {
                _rsm = buildRsm()
            }
            return _rsm!!
        }

    fun Nt.asStart(): Nt {
        if (this@Grammar::startNt.isInitialized) {
            throw Exception("Nonterminal ${nonterm.name} is already initialized")
        }
        startNt = this
        return this
    }

    /**
     * Create a named non-terminal dynamically (without property delegates).
     * The returned `Nt` is registered in this grammar and can be initialized later via `/=`.
     */
    fun nt(name: String): Nt = Nt(name).also { nonTerms.add(it) }

    /**
     * Create and register a named non-terminal with an already-known right-hand side.
     */
    fun nt(name: String, rhs: Regexp): Nt = Nt(rhs, name).also { nonTerms.add(it) }


    /**
     * Builds a Rsm for the grammar
     */
    private fun buildRsm(): RsmState {
        nonTerms.forEach { it.buildRsmBox() }
        //if nonterminal not initialized -- it will be checked in buildRsmBox()
        fictitiousStartNt = Nt(startNt, "fictiveStart")
        fictitiousStartNt.buildRsmBox()
        return fictitiousStartNt.nonterm.startState
    }
}
