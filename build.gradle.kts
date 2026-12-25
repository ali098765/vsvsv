// Top-level build file where you can add configuration options common to all sub-projects/modules.
plugins {
  alias(libs.plugins.android.application) apply false
  alias(libs.plugins.kotlin.compose) apply false
  alias(libs.plugins.google.devtools.ksp) apply false
  alias(libs.plugins.secrets) apply false
  // google-services plugin is disabled because this app uses direct user-entered Gemini API keys without Firebase/google-services.json.
  // alias(libs.plugins.google.services) apply false
}
