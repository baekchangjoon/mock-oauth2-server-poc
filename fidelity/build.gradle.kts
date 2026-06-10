plugins {
    java
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    testImplementation("io.rest-assured:rest-assured:5.5.0")
    testImplementation("com.fasterxml.jackson.core:jackson-databind:2.18.2")
    testImplementation("org.assertj:assertj-core:3.26.3")
}

// 기본 test 태스크: 환경이 필요 없는 단위 검증만 (golden self-validation)
tasks.test {
    useJUnitPlatform {
        excludeTags("contract", "canary")
    }
}

// compose 환경이 떠 있을 때 실행하는 mock-vs-golden 계약 테스트
tasks.register<Test>("contractTest") {
    useJUnitPlatform {
        includeTags("contract")
    }
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    outputs.upToDateWhen { false }
}

// 실 provider 자격증명(env)이 있을 때만 의미 있는 카나리
tasks.register<Test>("canaryTest") {
    useJUnitPlatform {
        includeTags("canary")
    }
    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    outputs.upToDateWhen { false }
}
