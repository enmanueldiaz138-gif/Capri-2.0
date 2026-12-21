plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.capri.assistant"
    // Etapa 9.8B: API 36 (Android 16), objetivo exigido a las apps
    // nuevas de Google Play.
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        // applicationId lo declara cada flavor (dimensión environment):
        //   dev        -> com.capri.assistant.dev  ("CAPRI Dev")
        //   production -> com.capri.assistant      ("CAPRI")
        //   internal   -> com.capri.assistant      ("CAPRI Test Interno")
        //                (pruebas internas de Play, Etapa 9.8A)
        minSdk = 31
        // targetSdk alineado con compileSdk (requisito de Play Store
        // para apps nuevas). La app no usa APIs afectadas por los
        // cambios de comportamiento de targetSdk 32-36 (sin
        // receivers, sin servicios, sin acceso a archivos ni
        // Bluetooth).
        targetSdk = 36
        // Etapa 9.8B: versionado único por paquete (compartido con
        // el futuro producción): cada subida a Play lo incrementa.
        versionCode = 3
        versionName = "2.0-9.8b"
    }

    // ETAPA 9.5 — variantes Dev / Production. Ambas compilan el
    // mismo código, conservan el motor local y la conexión externa
    // DESACTIVADA: los valores de conexión se inyectan por variante
    // como BuildConfig y en el repositorio permanecen SIEMPRE
    // vacíos (sin endpoints, tokens, claves ni secretos).
    //
    // ETAPA 9.8A — variante `internal` para pruebas internas de
    // Google Play: package ID oficial (`com.capri.assistant`),
    // etiqueta identificativa (`CAPRI Test Interno`) y conexión
    // EXCLUSIVAMENTE al Worker Dev, con valores inyectados por
    // propiedades LOCALES de Gradle (jamás versionadas en Git):
    //
    //   -PcapriDevWorkerEndpoint=https://…  URL del Worker Dev
    //   -PcapriGcpProjectNumber=123456789   proyecto Google Cloud
    //
    // o en el `gradle.properties` LOCAL del equipo (no el del
    // repositorio). Por defecto: endpoint VACÍO y proyecto 0 →
    // conexión DESACTIVADA. Sin claves privadas, tokens ni
    // credenciales; sin firma release ni credenciales de
    // publicación. La regla que decide si puede construirse el
    // cliente externo vive en `CapriAiConfig.canBuildExternalClient`
    // (internal exige endpoint HTTPS del entorno Dev y proyecto > 0;
    // Dev y Production quedan como hasta ahora).
    flavorDimensions += "environment"

    // Valores LOCALES de configuración (Etapa 9.8A). Lectura
    // tolerante: todo valor ausente o inválido cae al valor por
    // defecto DESACTIVADO (vacío / 0). Nunca se escriben en Git.
    val capriDevWorkerEndpoint: String =
        (project.findProperty("capriDevWorkerEndpoint") as String?)?.trim().orEmpty()
    val capriGcpProjectNumber: Long =
        (project.findProperty("capriGcpProjectNumber") as String?)?.toLongOrNull() ?: 0L
    // El endpoint se inserta como literal de cadena de BuildConfig:
    // se escapan comillas y barras para que un valor local hostil no
    // pueda romper ni inyectar código en la compilación.
    val capriDevEndpointLiteral: String =
        "\"" + capriDevWorkerEndpoint.replace("\\", "\\\\").replace("\"", "\\\"") + "\""

    productFlavors {
        create("dev") {
            dimension = "environment"
            applicationId = "com.capri.assistant.dev"
            // La MISMA etiqueta en resValue (APK) y BuildConfig
            // (pruebas): CI verifica con aapt que coinciden.
            val appLabel = "CAPRI Dev"
            resValue("string", "app_name", appLabel)
            buildConfigField("String", "APP_LABEL", "\"" + appLabel + "\"")
            buildConfigField("String", "CAPRI_ENDPOINT", "\"\"")
            // Número de proyecto de Google Cloud para Play
            // Integrity (Etapa 9.7). PROPIEDAD PÚBLICA de
            // compilación: 0 = SIN CONFIGURAR. Sin número de
            // proyecto la conexión externa queda DESACTIVADA.
            // NO es un secreto. APP_TOKEN fue eliminado: la
            // autenticación es Play Integrity.
            buildConfigField("long", "CAPRI_GCP_PROJECT_NUMBER", "0L")
        }
        create("production") {
            dimension = "environment"
            applicationId = "com.capri.assistant"
            val appLabel = "CAPRI"
            resValue("string", "app_name", appLabel)
            buildConfigField("String", "APP_LABEL", "\"" + appLabel + "\"")
            buildConfigField("String", "CAPRI_ENDPOINT", "\"\"")
            buildConfigField("long", "CAPRI_GCP_PROJECT_NUMBER", "0L")
        }
        create("internal") {
            dimension = "environment"
            // Package ID OFICIAL: el mismo que producción. El Worker
            // solo verifica `com.capri.assistant` (sin paquetes
            // alternativos), y esta variante existe precisamente
            // para probar Play Integrity con el paquete real.
            applicationId = "com.capri.assistant"
            val appLabel = "CAPRI Test Interno"
            resValue("string", "app_name", appLabel)
            buildConfigField("String", "APP_LABEL", "\"" + appLabel + "\"")
            // Configuración LOCAL (por defecto desactivada):
            buildConfigField("String", "CAPRI_ENDPOINT", capriDevEndpointLiteral)
            buildConfigField("long", "CAPRI_GCP_PROJECT_NUMBER", "${capriGcpProjectNumber}L")
        }
    }

    // ETAPA 9.8B — firma EXCLUSIVA de internalRelease (AAB para el
    // track interno de Google Play). La clave de subida vive FUERA
    // del repositorio y solo se inyecta como propiedades EXTERNAS de
    // Gradle (p. ej. en ~/.gradle/gradle.properties del usuario):
    //
    //   capriUploadKeystore=/ruta/absoluta/capri-upload.jks
    //   capriUploadStorePassword=…
    //   capriUploadKeyAlias=capri-upload
    //   capriUploadKeyPassword=…
    //
    // Sin esas propiedades el bundle queda SIN FIRMAR (estado de CI,
    // que valida sin claves reales). Nunca en Git.
    val capriUploadKeystore: String =
        (project.findProperty("capriUploadKeystore") as String?)?.trim().orEmpty()
    val capriUploadStorePassword: String =
        (project.findProperty("capriUploadStorePassword") as String?).orEmpty()
    val capriUploadKeyAlias: String =
        (project.findProperty("capriUploadKeyAlias") as String?).orEmpty()
    val capriUploadKeyPassword: String =
        (project.findProperty("capriUploadKeyPassword") as String?).orEmpty()

    signingConfigs {
        if (capriUploadKeystore.isNotEmpty()) {
            create("capriUpload") {
                storeFile = rootProject.file(capriUploadKeystore)
                storePassword = capriUploadStorePassword
                keyAlias = capriUploadKeyAlias
                keyPassword = capriUploadKeyPassword
            }
        }
    }

    buildTypes {
        release {
            // Firma real SOLO con propiedades externas (local).
            if (capriUploadKeystore.isNotEmpty()) {
                signingConfig = signingConfigs.getByName("capriUpload")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// ETAPA 9.8B — deshabilitación ESTRUCTURAL de las variantes release
// de dev y production: solo `internalRelease` puede generar un
// bundle (AAB). Sin esta regla no existe ninguna orden que pueda
// empaquetar o firmar dev/production como release.
androidComponents {
    beforeVariants(selector().withBuildType("release")) { variantBuilder ->
        if (variantBuilder.name != "internalRelease") {
            variantBuilder.enable = false
        }
    }
}

dependencies {
    val composeBom = platform("androidx.compose:compose-bom:2024.06.00")
    implementation(composeBom)

    implementation("androidx.core:core-ktx:1.13.1")
    implementation("androidx.activity:activity-compose:1.9.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")

    // Play Integrity Standard API (Etapa 9.7): biblioteca
    // oficial de Google. El APK NUNCA contiene credenciales de
    // Google: solo solicita tokens de integridad; la verificación
    // la hace el Worker contra Google.
    implementation("com.google.android.play:integrity:1.4.0")
    // Tareas de Play Services (Tasks.await) que usa el proveedor
    // de tokens de integridad.
    implementation("com.google.android.gms:play-services-tasks:18.2.0")

    testImplementation("junit:junit:4.13.2")
}
