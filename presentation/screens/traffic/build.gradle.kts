// The traffic screen, independent of any GUI toolkit: its view models (state + behaviour), its layout spec per
// size class and its remembered settings. GUI adapters (JavaFX today, Compose later) only draw and bind.
plugins {
    id("wirelens.java-conventions")
}

dependencies {
    api(project(":presentation:layout"))
    api(project(":presentation:observable"))
    api(project(":contexts:relay"))
    api(project(":contexts:inspection"))
}
