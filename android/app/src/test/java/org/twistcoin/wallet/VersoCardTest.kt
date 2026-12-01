package org.twistcoin.wallet

import org.junit.Assert.*
import org.junit.Test

/**
 * Vectors made by running Verso's own published code (VersoLib-JS 0.9.3 / BitcoinLib-JS) on a disposable test card
 * with fixed bytes and known passwords. No real card or funds.
 */
class VersoCardTest {
    private val unicode="! -=^?o~'Xbyau=|{E,*s mLERG_JD4I0(e96,ujWPU_QP~/bi&D@XEUarIl| %A,gen+.9w:RoVz)_Fj6/+6OO"
    private val ascii="! -=^?o~'Xbyau=|{E,*s -uE%zwlR[Yx,cC5P;wl-e8N{+gn>3J/-u9!Gl[| %A,gen+.9w:RoVz)_Fj6/+6OO"
    private val wif="5KTmucGQCkGge9jYurnhdnXHhTf9MnKfveYpGW8q1mnQ4yHEFR8"
    private val address="1GhokeXCZZN9i2oPhfVkWtvyQaGCuvtEyC"

    @Test fun rightPasswordGivesVersosKeyAndAddress() {
        listOf(unicode to "correct horse £ 2014",ascii to "Summer2014!").forEach { (qr,password) ->
            val card=VersoCard.parse(qr)!!
            assertEquals(VersoCard.Kind.Silver,card.kind)
            assertEquals(address,card.address)
            VersoCard.unlock(card,password)!!.use { key -> assertEquals(wif,key.toWif()) }
        }
    }
    @Test fun wrongPasswordGivesNothing() {
        assertNull(VersoCard.unlock(VersoCard.parse(ascii)!!,"summer2014!"))
        assertNull(VersoCard.unlock(VersoCard.parse(unicode)!!,"correct horse £ 2015"))
    }
    @Test fun goldCardsAndOtherTextAreRecognisedButNotOpened() {
        val gold=VersoCard.parse("\""+ascii.drop(1))!!
        assertEquals(VersoCard.Kind.Gold,gold.kind)
        assertThrows(IllegalArgumentException::class.java) { VersoCard.unlock(gold,"Summer2014!") }
        assertNull(VersoCard.parse(wif))
        assertNull(VersoCard.parse("1GhokeXCZZN9i2oPhfVkWtvyQaGCuvtEyC"))
        assertNull(VersoCard.parse("a b c"))
    }
}
