plugins {
  id("voice.library")
  id("voice.compose")
}

dependencies {
  api(projects.core.data.api)
  api(projects.core.datastore)
  implementation(projects.core.initializer)
  implementation(projects.core.strings)
  implementation(libs.lifecycle.compose)
  implementation(libs.materialKolor)
  implementation(libs.coil)
  implementation(libs.coil.network)
  implementation(libs.navigation3.ui)
}
