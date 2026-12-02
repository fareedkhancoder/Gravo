# Gravo authentication and onboarding notes

## Firebase Authentication configuration

Enable **Phone** and **Google** in Firebase Authentication. Google sign-in must use the web client ID in `default_web_client_id` as the server client ID. Keep Firebase's **One account per email address** setting disabled only if the product requires distinct Firebase accounts to reuse the same Firebase Auth email address. With that setting enabled, Firebase can reject a Google credential whose email is already used by another Firebase account with `account-exists-with-different-credential`; the app displays a recovery message and does not link credentials. Review the setting in the target Firebase project before release. See the [Firebase Android collision exception reference](https://firebase.google.com/docs/reference/android/com/google/firebase/auth/FirebaseAuthUserCollisionException).

Phone-only accounts and Google accounts are never linked by the app. Firestore customer data is keyed only by Firebase UID at `users/{uid}` and addresses are nested under that same UID.

## Entry and onboarding

All authentication success and restored sessions go through `CustomerEntryCoordinator`. The coordinator requires a server-readable customer document with a nonblank `name`, a default address in `users/{uid}/addresses`, and an explicit `isServiceable == true` value in `analytics/pincode-{pincode}`. A profile is completed by saving the canonical `name` field; profile image remains optional. Referral codes are not shown because this project has no existing referral redemption flow.

The app repository does not currently contain a `firestore.rules` or `storage.rules` source file. No Firebase rules were created or deployed as part of this change. Confirm the deployed rules permit authenticated customers to read/write only their own `users/{uid}` profile and nested addresses, and permit profile image access only under `users/{uid}/profile/` before release.
