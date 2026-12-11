# Optional V2 native Compose checks

These deterministic fixtures exist only in the opt-in test source set. Production UI never reads them. The standard build has no new dependency or Gradle change.

From apps/android, on a host with JDK 17+ and the configured Android SDK:

    ./gradlew -I visual-tests/visual.gradle -Pkotlin.incremental=false :app:testDebugUnitTest --tests app.shixu.visual.V2VisualTest

On PowerShell quote the property argument if necessary:

    ./gradlew.bat -I visual-tests/visual.gradle '-Pkotlin.incremental=false' :app:testDebugUnitTest --tests app.shixu.visual.V2VisualTest

The initial run downloads Robolectric's native graphics runtime and Android 34 framework. Screenshots go to build/reports/v2-ui/screenshots. The harness overrides the Application only for tests and does not initialize an authenticated session or call a backend.

Coverage: focus idle/running/bound/free selectors, both timer modes at 200% text size, auth in both themes, calendar empty time map, energy score/ruler/curve in both themes and curve scrubbing, review completion and energy bars, settings identity/reminder choices in both themes including a non-preset value, rescue comparison cards, and an assistant proposal.

Scope: these are native component renders, not complete device navigation screenshots. Full dock/navigation, animated frames, system keyboard, a populated team recommendation, and the complete assistant conversation were not visually verified.

After using the harness, run the required unmodified build:

    ./gradlew :app:compileDebugKotlin :app:testDebugUnitTest :app:assembleDebug
