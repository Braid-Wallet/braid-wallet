package org.twistcoin.wallet

/** Immutable public review. Credentials must be requested only after displaying this exact object. */
internal class SendReview(recipient: TwistAddress, change: TwistAddress, plan: SpendPlan, private val createdAtMillis: Long) {
    val recipientText = recipient.text
    private val recipientScript = recipient.script.copyOf()
    private val changeScript = change.script.copyOf()
    val amount = plan.amount
    val fee = plan.fee
    val changeAmount = plan.change
    private val reviewedPlan = plan.copy(inputs=plan.inputs.toList())
    private var consumed = false
    init { require(createdAtMillis >= 0) }
    @Synchronized fun authorize(nowMillis: Long, deviceUnlocked: Boolean, recipient: TwistAddress, change: TwistAddress, freshPlan: SpendPlan): SpendPlan {
        require(!consumed) { "This Send confirmation has already been used" }
        require(nowMillis >= createdAtMillis && nowMillis-createdAtMillis <= 120_000) { "Send review expired; refresh and review again" }
        require(deviceUnlocked) { "Device unlock is required" }
        require(recipient.text == recipientText && recipient.script.contentEquals(recipientScript) && change.script.contentEquals(changeScript)) { "Send destination changed" }
        require(freshPlan == reviewedPlan) { "Inputs or fee changed; review again" }
        consumed = true
        return reviewedPlan.copy(inputs=reviewedPlan.inputs.toList())
    }
}
