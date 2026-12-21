plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.capri.assistant"
    compileSdk = 34
    buildToolsVersion = "34.0.0"

    defaultConfig {
        // applicationId lo declara cada flavor (dimensión environment):
        //   dev        -> com.capri.assistant.dev  ("CAPRI Dev")
        //   production -> com.capri.assistant      ("CAPRI")
        minSdk = 31
        // targetSdk alineado con compileSdk (requisito de Play Store
        // desde 2024). La app no usa APIs afectadas por los cambios
        // de comportamiento de targetSdk 32-34 (sin receivers, sin
        // servicios, sin acceso a archivos ni Bluetooth).
        targetSdk = 34
        versionCode = 2
        versionName = "2.0-etapa2"
    }

    // ETAPA 9.5 — variantes Dev / Production. Ambas compilan el
    // mismo código, conservan el motor local y la conexión externa
    // DESACTIVADA: los valores de conexión se inyectan por variante
    // como BuildConfig y en el repositorio permanecen SIEMPRE
    // vacíos (sin endpoints, tokens, claves ni secretos).
    flavorDimensions += "environment"

    productFlavors {
        create("dev") {
            dimension = "environment"
            applicationId = "com.capri.assistant.dev"
            resValue("string", "app_name", "CAPRI Dev")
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
            resValue("string", "app_name", "CAPRI")
            buildConfigField("String", "CAPRI_ENDPOINT", "\"\"")
            buildConfigField("long", "CAPRI_GCP_PROJECT_NUMBER", "0L")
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
