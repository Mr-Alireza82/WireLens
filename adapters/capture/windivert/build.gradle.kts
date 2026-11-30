// Driven adapter: watches the relay's TCP segments (SYN, SYN-ACK, ACK, FIN, RST) on Windows with WinDivert
// (https://reqrypt.org/windivert.html, LGPLv3; the unmodified WinDivert.dll and WinDivert64.sys ship next to the
// app and are loaded at run time through JNA). Needs administrator rights; without them the feature turns itself off.
plugins {
    id("wirelens.java-conventions")
}

dependencies {
    implementation(project(":contexts:relay"))
    implementation(libs.jna)
}
