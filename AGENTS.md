
# Gravo Android Project Instructions

## Project identity
- Application: Gravo
- Language: Java
- UI: Android XML layouts
- Package: com.gravo.Meher
- Application ID: com.gravo.Meher
- Architecture: MVVM with repositories
- Remote database: Firebase Firestore
- Authentication: Firebase Authentication
- Local database: Room

## Architecture rules
- Inspect existing implementations before modifying them.
- Preserve existing business logic unless changes are required.
- Keep Activities focused on UI and navigation.
- Keep ViewModels responsible for UI state.
- Keep repositories responsible for data operations.
- Use asynchronous operations.
- Avoid duplicate repositories and business logic.
- Preserve existing package conventions.

## Authentication rules
- Phone and Google accounts must remain separate.
- Never automatically link providers.
- Firebase UID is the customer identity boundary.
- All authentication methods must use one customer-entry pipeline.
- Never navigate to Home before customer eligibility succeeds.

## Customer profile
- Full name is required.
- Profile picture is optional.
- Referral code is optional when supported.
- Never create or request a username.
- Preserve the existing customer document schema.
- Never overwrite existing profile data with incomplete data.

## Address rules
- Every customer needs a serviceable default address before Home.
- The first saved address must become default.
- Only one address per customer may be default.
- Require isServiceable == true.
- A missing serviceability value is not approval.
- Keep Firestore and Room mappings consistent.
- Address data must always be scoped by UID.

## Android implementation
- Preserve Java and XML.
- Do not migrate to Compose without approval.
- Respect Activity and Fragment lifecycles.
- Prevent duplicate operations.
- Handle loading, success and failure states.
- Never block the Android main thread.
- Do not use destructive Room migrations.
- Preserve existing navigation, cart, orders and product features.

## Security
- Never add permissive Firestore rules.
- Never trust client-controlled admin roles.
- Never deploy Firebase rules without approval.
- Do not access or modify production Firebase data.
- Never commit service-account credentials, keystores or passwords.
- Never log OTPs, ID tokens or private customer information.

## Engineering workflow
- Inspect the Git working tree before changes.
- Identify existing dependencies and callers before refactoring.
- Work in small, verifiable phases.
- Run the appropriate Gradle build and tests.
- Review all diffs before finishing.
- Report actual build and test results.
- Never claim success without verification.
