plugins { alias(libs.plugins.kotlin.jvm) }

group = "com.keltam.kore.buildlogic"
version = "local"

dependencies {
    compileOnly(libs.kotlin.compiler.embeddable)
    testImplementation(libs.kctfork.core)
    testImplementation(libs.kotlin.test.junit)
}
