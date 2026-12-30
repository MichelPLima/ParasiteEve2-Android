plugins {
    id("com.android.application")
}

val raiz = rootProject.layout.projectDirectory.dir("..").asFile

android {
    namespace = "io.github.michelplima.parasiteeve2"
    compileSdk = 36
    ndkVersion = "28.2.13676358"

    defaultConfig {
        applicationId = "io.github.michelplima.parasiteeve2"
        minSdk = 29
        targetSdk = 36
        // A cada release, aumente os dois. -PversaoTeste=0.0.1 faz um APK "antigo", para testar a atualização pelo app
        versionCode = 2
        versionName = findProperty("versaoTeste") as String? ?: "0.13.0-android.2"
        buildConfigField("String", "REPOSITORIO", "\"MichelPLima/ParasiteEve2-Android\"") // onde o app procura atualizações
        // O jogo descompilado guarda ponteiros de 32 bits do PlayStation na própria memória: só roda em processo de 32 bits
        ndk { abiFilters += "armeabi-v7a" }
    }

    buildTypes {
        // A mesma chave do debug: um APK atualiza o outro sem desinstalar, o que apagaria os saves
        getByName("release") { signingConfig = signingConfigs.getByName("debug") }
    }

    buildFeatures { buildConfig = true }

    sourceSets.getByName("main") { assets.directories.add(layout.buildDirectory.dir("avisos").get().asFile.path) }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    lint { disable += "Aligned16KB" } // 32 bits: a regra das páginas de 16 KB não se aplica
}

dependencies { testImplementation("junit:junit:4.13.2") }

/** As licenças de tudo que vai no APK, em assets/licencas. */
val copiarLicencas = tasks.register<Sync>("copiarLicencas") {
    into(layout.buildDirectory.dir("avisos/licencas"))
    from(raiz.resolve("android/licencas"))
    from(raiz.resolve("LICENSE")) { rename { "PE2PC.txt" } }
    from(raiz.resolve("crates/pe2-host/res/fonts")) { include("*.txt", "*LICENSE*") }
}

// A libpe2.so é feita antes, por android/tools/build_game_arm.py e build_native.py
val conferirNativo = tasks.register("conferirNativo") {
    val lib = file("src/main/jniLibs/armeabi-v7a/libpe2.so")
    doLast { if(!lib.isFile) throw GradleException("Falta $lib: rode antes os scripts de android/tools (veja android/README.md)") }
}
tasks.named("preBuild") { dependsOn(copiarLicencas, conferirNativo) }

// O Kotlin copia BuildConfig.VERSION_NAME para dentro de quem o usa e, ao recompilar só o que mudou, deixava a versão
// anterior no app. Versão nova = Kotlin inteiro de novo.
tasks.matching { it.name.startsWith("compile") && it.name.endsWith("Kotlin") }.configureEach {
    inputs.property("versaoDoApp", android.defaultConfig.versionName.orEmpty())
}
