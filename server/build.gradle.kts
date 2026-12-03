plugins { java }

repositories { mavenCentral() }

dependencies {
    implementation(files(rootProject.project(":core").layout.buildDirectory.dir("classes/modern")))
    implementation("org.python:jython-slim:2.7.4")
    implementation("org.eclipse.lsp4j:org.eclipse.lsp4j:0.24.0")
    implementation("org.eclipse.lsp4j:org.eclipse.lsp4j.jsonrpc:0.24.0")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java { toolchain { languageVersion.set(JavaLanguageVersion.of(17)) } }
tasks.compileJava { options.release.set(17); dependsOn(":core:compileJavaModern") }
val jythonStandalone: Configuration by configurations.creating
dependencies { jythonStandalone("org.python:jython-standalone:2.7.4") }

tasks.test {
    useJUnitPlatform()
    doFirst { systemProperty("jython.standalone", jythonStandalone.singleFile.path) }
    dependsOn(":core:testlibJar")
    systemProperty("testlib.jar", rootProject.project(":core").layout.buildDirectory.file("testlib/testlib.jar").get().asFile.path)
}

tasks.jar {
    archiveBaseName.set("jython-ls-server")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    dependsOn(":core:compileJavaModern")
    from(provider { configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    manifest { attributes("Main-Class" to "jythonls.server.Main", "Implementation-Version" to project.version.toString()) }
}
