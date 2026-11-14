plugins { alias(libs.plugins.kotlin.jvm); alias(libs.plugins.kotlin.serialization); alias(libs.plugins.ktor) }
group = "com.firechannel"; version = "0.1.0"
application { mainClass.set("com.firechannel.qoe.MainKt") }
kotlin { jvmToolchain(17) }
dependencies {
    implementation(libs.ktor.server.core); implementation(libs.ktor.server.netty)
    implementation(libs.ktor.server.content.negotiation); implementation(libs.ktor.server.cors); implementation(libs.ktor.serialization.json)
    implementation(libs.serialization.json); implementation(libs.logback); implementation(libs.json.schema.validator)
    testImplementation(libs.ktor.server.test.host); testImplementation(libs.kotlin.test)
}
// The event contract is the shared schema in fc-contracts, packaged as a resource so validation can't drift from it.
sourceSets["main"].resources.srcDir(rootDir.resolve("../fc-contracts/schemas"))
tasks.test { reports.junitXml.required.set(true) }
