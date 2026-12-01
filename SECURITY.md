# Security

## What the app does to protect you

- Recovery words and private keys are created on the phone and stored only there, encrypted with an Android Keystore key (AES-GCM) that needs your phone unlock.
- Every payment is shown for review and needs your phone unlock before it is signed. Reviews expire after two minutes.
- Coins are checked against the transactions that created them before they are spent; fees, change and amounts are checked again before signing.
- A payment is never broadcast twice automatically. If the outcome is unclear, the app says so and asks you not to send again.
- Screens showing recovery words or private keys block screenshots unless you turn on "Allow screen capture".
- Wallet files are excluded from Android cloud backup.

## Limits

- Not independently audited. Use small amounts until you are comfortable.
- The phone does not fully validate the TwistCoin, Bitcoin or Bitcoin Cash chains; it relies on servers for balances and history, with checks against the wrong chain and tampered transactions.
- Anyone with your recovery words can take your coins. Never type them into a website or share a photo of them.

## Reporting a problem

Please open an issue. For anything that could put funds at risk, describe it in general terms first and ask for a private contact before posting details.
