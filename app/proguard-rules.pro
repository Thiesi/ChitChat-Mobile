# Only rules that a concrete integration requires, each reviewed.
# androidx.credentials: its classes for password managers name androidx.biometric, which the build leaves out. The app never
# reaches them (docs/milestones/passkeys.md).
-dontwarn androidx.biometric.**
