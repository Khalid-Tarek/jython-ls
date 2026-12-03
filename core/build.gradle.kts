plugins {
    java
}

repositories {
    mavenCentral()
}

val jythonVersion = "2.7.4"
val modernRelease = providers.gradleProperty("modernRelease").get().toInt()

val jython: Configuration by configurations.creating

dependencies {
    compileOnly("org.python:jython-slim:$jythonVersion")
    testImplementation("org.python:jython-slim:$jythonVersion")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    jython("org.python:jython-slim:$jythonVersion")
}

tasks.compileJava {
    options.release.set(8)
}

// Tiny Java library used as a test classpath (see src/testlib)
val testlibSet = sourceSets.create("testlib")
val testlibDir = layout.buildDirectory.dir("testlib")

tasks.named<JavaCompile>(testlibSet.compileJavaTaskName) {
    options.release.set(8)
}

val testlibJar by tasks.registering(Jar::class) {
    archiveFileName.set("testlib.jar")
    destinationDirectory.set(testlibDir)
    from(testlibSet.output)
    exclude("testlib/missing/**") // referenced by testlib.broken, deliberately absent
}

val testlibSourcesJar by tasks.registering(Jar::class) {
    archiveFileName.set("testlib-sources.jar")
    destinationDirectory.set(testlibDir)
    from(testlibSet.allJava)
}

val testlibBrokenJar by tasks.registering(Jar::class) {
    archiveFileName.set("testlib-broken.jar")
    destinationDirectory.set(testlibDir)
    from(testlibSet.output)
    include("testlib/broken/**")
}

val jythonStandalone: Configuration by configurations.creating
dependencies { jythonStandalone("org.python:jython-standalone:2.7.4") }

fun Test.useTestlib() {
    // Jython Lib/ source for the stdlib tests (parsed, never imported)
    doFirst { systemProperty("jython.standalone", jythonStandalone.singleFile.path) }
    dependsOn(testlibJar, testlibSourcesJar, testlibBrokenJar)
    val dir = testlibDir.get().asFile
    systemProperty("testlib.jar", File(dir, "testlib.jar").path)
    systemProperty("testlib.sources", File(dir, "testlib-sources.jar").path)
    systemProperty("testlib.broken", File(dir, "testlib-broken.jar").path)
}

tasks.test {
    useJUnitPlatform()
    useTestlib()
}

val sourceMain = sourceSets.main.get()

val compileJavaModern by tasks.registering(JavaCompile::class) {
    source = sourceMain.allJava
    classpath = sourceMain.compileClasspath
    destinationDirectory.set(layout.buildDirectory.dir("classes/modern"))
    options.release.set(modernRelease)
}

val jarJava8 by tasks.registering(Jar::class) {
    archiveClassifier.set("java8")
    from(sourceMain.output)
}

val jarModern by tasks.registering(Jar::class) {
    archiveClassifier.set("java$modernRelease")
    from(compileJavaModern)
}

val cliJar by tasks.registering(Jar::class) {
    archiveClassifier.set("cli")
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(compileJavaModern)
    from(provider { jython.map { if (it.isDirectory) it else zipTree(it) } })
    exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA")
    manifest { attributes("Main-Class" to "jythonls.cli.Main") }
}

base.archivesName.set("jython-ls-core")

tasks.jar { enabled = false }

tasks.withType<Jar>().configureEach {
    manifest { attributes("Implementation-Version" to project.version.toString()) }
}

tasks.assemble {
    dependsOn(jarJava8, jarModern, cliJar)
}

// Same parser tests against Jython 2.7.1 (the older parser API surface)
val test271Runtime: Configuration by configurations.creating

dependencies {
    test271Runtime("org.python:jython-standalone:2.7.1")
    test271Runtime(platform("org.junit:junit-bom:5.11.4"))
    test271Runtime("org.junit.jupiter:junit-jupiter")
    test271Runtime("org.junit.platform:junit-platform-launcher")
}

val test271 by tasks.registering(Test::class) {
    group = "verification"
    description = "Runs the parser and binder tests on Jython 2.7.1"
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = files(sourceSets.test.get().output, sourceSets.main.get().output, test271Runtime)
    useJUnitPlatform()
    useTestlib()
    filter {
        includeTestsMatching("jythonls.core.parse.*")
        includeTestsMatching("jythonls.core.lint.*")
        includeTestsMatching("jythonls.cli.*")
        includeTestsMatching("jythonls.core.java.*")
        includeTestsMatching("jythonls.core.pylib.*")
        includeTestsMatching("jythonls.core.infer.*")
        includeTestsMatching("jythonls.core.EngineTest")
        includeTestsMatching("jythonls.core.features.*")
        includeTestsMatching("jythonls.core.model.BinderTest") // BuiltinsTest compares against the 2.7.4 runtime
    }
}

tasks.check { dependsOn(test271) }
