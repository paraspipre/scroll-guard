plugins {
    id("org.jetbrains.kotlin.jvm") version "2.2.20"
    application
}
dependencies { implementation("com.google.ai.edge.litertlm:litertlm-jvm:0.16.1") }
application { mainClass.set("LabKt") }
