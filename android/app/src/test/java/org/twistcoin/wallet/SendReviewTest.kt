package org.twistcoin.wallet
import org.junit.Test
import org.junit.Assert.*

class SendReviewTest {
    private val address=TwistAddress.parse(TwistAddress.EXAMPLE_ADDRESS)
    private val output=VerifiedOutput(OutputClaim("11".repeat(32),0,10_000,1),false)
    private val plan=SpendPlanner.plan(listOf(output),200,5_000,2,22)
    @Test fun requiresUnlockExactReviewAndSingleUse() {
        val review=SendReview(address,address,plan,1000)
        assertThrows(IllegalArgumentException::class.java) { review.authorize(2000,false,address,address,plan) }
        assertThrows(IllegalArgumentException::class.java) { review.authorize(2000,true,address,address,plan.copy(fee=plan.fee+1)) }
        assertEquals(plan,review.authorize(2000,true,address,address,plan))
        assertThrows(IllegalArgumentException::class.java) { review.authorize(2001,true,address,address,plan) }
    }
    @Test fun expiresAndRejectsDestinationMutation() {
        assertThrows(IllegalArgumentException::class.java) { SendReview(address,address,plan,1000).authorize(121001,true,address,address,plan) }
        assertThrows(IllegalArgumentException::class.java) { SendReview(address,address,plan,1000).authorize(999,true,address,address,plan) }
        val review=SendReview(address,address,plan,1000)
        val changed=address.copy(script=address.script.copyOf().apply { this[lastIndex]=(this[lastIndex].toInt() xor 1).toByte() })
        assertThrows(IllegalArgumentException::class.java) { review.authorize(2000,true,changed,address,plan) }
        val mutable=address.copy(script=address.script.copyOf())
        val isolated=SendReview(mutable,address,plan,1000)
        mutable.script[2]=(mutable.script[2].toInt() xor 1).toByte()
        assertEquals(plan,isolated.authorize(2000,true,address,address,plan))
    }
}
