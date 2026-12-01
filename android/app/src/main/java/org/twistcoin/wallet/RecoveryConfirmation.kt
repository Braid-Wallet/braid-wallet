package org.twistcoin.wallet

/** Keeps secrets out of data-class toString and rejects incomplete backup challenges. */
internal class RecoveryConfirmation(words: List<String>) : AutoCloseable {
    private val expected = words.toMutableList()
    private var closed = false
    val positions: List<Int>
    init {
        require(words.size == 24)
        org.bitcoinj.crypto.MnemonicCode.INSTANCE.check(words)
        val random=java.security.SecureRandom()
        val selected=linkedSetOf<Int>()
        while(selected.size < 3) selected.add(random.nextInt(24)+1)
        positions = selected.sorted()
    }
    fun verify(answers: List<String>): Boolean {
        check(!closed)
        return answers.size == positions.size && positions.indices.all {
            matches(it, answers[it])
        }
    }
    fun matches(index: Int, answer: String): Boolean {
        check(!closed)
        return answer.trim().lowercase(java.util.Locale.ROOT) == expected[positions[index]-1]
    }
    override fun close() { expected.clear(); closed = true }
}
