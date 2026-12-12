import org.jetbrains.kotlin.gradle.dsl.KotlinVersion

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.spotless)
    alias(libs.plugins.maven.publish)
}

description = "Spring Batch ItemReaders (cursor, paging) for JetBrains Exposed"

kotlin {
    explicitApi()
    jvmToolchain(17)
    compilerOptions {
        // Exposed 1.6이 Kotlin 2.3으로 컴파일돼 있어 사용자는 어차피 Kotlin 2.2 이상이 필요하다. 같은 기준에 맞춘다.
        apiVersion.set(KotlinVersion.KOTLIN_2_3)
        languageVersion.set(KotlinVersion.KOTLIN_2_3)
    }
}

dependencies {
    // 사용자가 쓰는 버전을 따른다 (POM에 안 들어감).
    compileOnly(libs.exposed.core)
    compileOnly(libs.exposed.jdbc)
    compileOnly(libs.spring.batch.infrastructure)

    testImplementation(libs.exposed.jdbc)
    testImplementation(libs.spring.batch.infrastructure)
    testImplementation(platform(libs.junit.bom))
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.assertk)
    testImplementation(platform(libs.testcontainers.bom))
    testImplementation(libs.testcontainers.junit.jupiter)
    testImplementation(libs.testcontainers.mysql)
    testImplementation(libs.testcontainers.postgresql)
    testRuntimeOnly(libs.junit.platform.launcher)
    testImplementation(libs.h2)
    testImplementation(libs.mysql)
    testImplementation(libs.postgresql)
    testRuntimeOnly(libs.slf4j.simple)
}

tasks.test {
    useJUnitPlatform()
}

tasks.jar {
    manifest { attributes("Automatic-Module-Name" to "io.github.shinseongsu.batch.exposed") }
}

// 순수 Kotlin: src 아래 .java 파일이 있으면 check 실패.
val noJavaSources =
    tasks.register("noJavaSources") {
        val javaSources = fileTree("src") { include("**/*.java") }
        inputs.files(javaSources)
        doLast {
            if (!javaSources.isEmpty) throw GradleException("Java sources are not allowed: ${javaSources.files}")
        }
    }
tasks.check { dependsOn(noJavaSources) }

spotless {
    kotlin {
        target("src/**/*.kt")
        ktlint(libs.versions.ktlint.get())
    }
    kotlinGradle {
        target("*.gradle.kts")
        ktlint(libs.versions.ktlint.get())
    }
}

mavenPublishing {
    publishToMavenCentral(automaticRelease = true)
    if (providers.gradleProperty("signingInMemoryKey").isPresent) signAllPublications()

    pom {
        name.set(project.name)
        description.set(project.description)
        url.set("https://github.com/shinseongsu/spring-batch-exposed-reader")
        inceptionYear.set("2026")
        licenses {
            license {
                name.set("The Apache License, Version 2.0")
                url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                distribution.set("repo")
            }
        }
        developers {
            developer {
                id.set("shinseongsu")
                name.set("shinseongsu")
                url.set("https://github.com/shinseongsu")
            }
        }
        scm {
            url.set("https://github.com/shinseongsu/spring-batch-exposed-reader")
            connection.set("scm:git:git://github.com/shinseongsu/spring-batch-exposed-reader.git")
            developerConnection.set("scm:git:ssh://git@github.com/shinseongsu/spring-batch-exposed-reader.git")
        }
    }
}
