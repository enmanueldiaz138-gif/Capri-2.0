import java.io.File
import java.security.KeyStore
import java.security.MessageDigest
import org.gradle.api.Action
import org.gradle.api.execution.TaskExecutionGraph

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

// ETAPA 9.9D — utilidades de verificación de la firma DEBUG
// persistente. Solo lectura de datos PÚBLICOS del certificado y
// comprobación de disponibilidad de la llave privada: nunca se
// imprimen contraseñas ni contenido del keystore.

fun cargarKeystoreCapri(archivo: File, claveAlmacen: String): KeyStore {
    for (tipo in listOf("PKCS12", "JKS")) {
        try {
            val ks = KeyStore.getInstance(tipo)
            archivo.inputStream().use { ks.load(it, claveAlmacen.toCharArray()) }
            return ks
        } catch (e: Exception) {
            // Formato o contraseña de almacenamiento no válidos: probar
            // el siguiente formato sin revelar detalles.
        }
    }
    throw GradleException(
        "9.9D: el keystore no es legible (¿ruta, formato o contraseña de almacenamiento?)"
    )
}

fun huellaCertificadoSha256(ks: KeyStore, alias: String): String {
    val certificado = ks.getCertificate(alias)
        ?: throw GradleException("9.9D: el alias indicado no existe en el keystore")
    val digest = MessageDigest.getInstance("SHA-256").digest(certificado.encoded)
    return digest.joinToString("") { byte: Byte -> (byte.toInt() and 0xff).toString(16).padStart(2, '0') }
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

    // ETAPA 9.9D (REF: 9.9D-REF) — firma DEBUG persistente OPCIONAL
    // para internalDebug. Identidad de firma estable y exclusiva de
    // pruebas internas, para que futuras APK de CAPRI Test Interno se
    // actualicen conservando los datos instalados. Se activa SOLO con
    // estas cinco propiedades EXTERNAS (p. ej. en
    // ~/.gradle/gradle.properties del usuario o variables
    // ORG_GRADLE_PROJECT_* en un entorno de CI autorizado):
    //
    //   capriDebugKeystore=/ruta/absoluta/capri-internal-debug.jks
    //   capriDebugStorePassword=…
    //   capriDebugKeyAlias=capri-internal-debug
    //   capriDebugKeyPassword=…
    //   capriDebugCertSha256=<huella SHA-256 esperada del certificado>
    //
    // Sin ellas el comportamiento es EXACTAMENTE el actual (firma
    // debug por defecto de AGP). La validación es DIFERIDA y acotada
    // (M-2): solo se ejecuta al firmar internalDebug. Configuración
    // incompleta = error. Si la huella del certificado no coincide con
    // la esperada, el proceso SE DETIENE antes de firmar: nunca se
    // firma con una identidad distinta de la declarada. Nunca en Git.
    // Nunca se imprimen contraseñas, contenido del keystore ni datos
    // sensibles.
    val capriDebugKeystore: String =
        (project.findProperty("capriDebugKeystore") as String?)?.trim().orEmpty()
    val capriDebugStorePassword: String =
        (project.findProperty("capriDebugStorePassword") as String?).orEmpty()
    val capriDebugKeyAlias: String =
        (project.findProperty("capriDebugKeyAlias") as String?).orEmpty()
    val capriDebugKeyPassword: String =
        (project.findProperty("capriDebugKeyPassword") as String?).orEmpty()
    val capriDebugCertSha256: String =
        (project.findProperty("capriDebugCertSha256") as String?)
            ?.trim()?.replace(":", "")?.replace(" ", "")?.lowercase().orEmpty()

    val capriDebugAlguno =
        capriDebugKeystore.isNotEmpty() || capriDebugStorePassword.isNotEmpty() ||
            capriDebugKeyAlias.isNotEmpty() || capriDebugKeyPassword.isNotEmpty() ||
            capriDebugCertSha256.isNotEmpty()
    val capriDebugCompleto =
        capriDebugKeystore.isNotEmpty() && capriDebugStorePassword.isNotEmpty() &&
            capriDebugKeyAlias.isNotEmpty() && capriDebugKeyPassword.isNotEmpty() &&
            capriDebugCertSha256.isNotEmpty()
    // ETAPA 9.9D-REF (M-2): la validación completa NO corre en la fase
    // de configuración: se difiere a gradle.taskGraph.whenReady y solo
    // se ejecuta cuando la ejecución va a FIRMAR internalDebug. Así,
    // internalRelease y las compilaciones de producción nunca dependen
    // de la configuración DEBUG, mientras que una compilación DEBUG mal
    // configurada sigue fallando de forma segura (fail-closed) antes de
    // firmar.

    signingConfigs {
        if (capriUploadKeystore.isNotEmpty()) {
            create("capriUpload") {
                storeFile = rootProject.file(capriUploadKeystore)
                storePassword = capriUploadStorePassword
                keyAlias = capriUploadKeyAlias
                keyPassword = capriUploadKeyPassword
            }
        }
        if (capriDebugCompleto) {
            create("capriDebug") {
                storeFile = rootProject.file(capriDebugKeystore)
                storePassword = capriDebugStorePassword
                keyAlias = capriDebugKeyAlias
                keyPassword = capriDebugKeyPassword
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

    // ETAPA 9.9D-REF (I-1) — la identidad persistente se aplica SOLO a
    // internalDebug. La API de variantes de AGP 8.9.2 expone la
    // propiedad como de solo lectura en Kotlin (sin setter público
    // tipado), por lo que la asociación usa el setter heredado del
    // runtime de AGP vía reflexión, ENDURECIDA con:
    //   1) comprobación del tipo de parámetro compatible; y
    //   2) LECTURA DE VUELTA: tras invocar, se relee la firma de la
    //      variante y se confirma que es la identidad declarada (misma
    //      instancia, o mismo fichero+alias). Si no se confirma, se
    //      registra el error y el proceso SE DETIENE antes de firmar:
    //      nunca se firma con una identidad distinta de la declarada.
    // Si el setter no existiera, el error queda diferido (M-2) y solo
    // detiene las compilaciones que van a firmar internalDebug.
    var errorAsociacionCapriDebug: String? = null
    if (capriDebugCompleto) {
        applicationVariants.all {
            if (name == "internalDebug") {
                try {
                    val configCapriDebug = signingConfigs.getByName("capriDebug")
                    val setter = javaClass.methods.firstOrNull { metodo ->
                        metodo.name == "setSigningConfig" && metodo.parameterCount == 1 &&
                            metodo.parameterTypes[0].isInstance(configCapriDebug)
                    } ?: javaClass.methods.firstOrNull { metodo ->
                        metodo.name == "setSigningConfig" && metodo.parameterCount == 1
                    } ?: throw GradleException(
                        "sin setter compatible de firma en la API de variantes de AGP"
                    )
                    setter.invoke(this, configCapriDebug)
                    val getter = javaClass.methods.firstOrNull { metodo ->
                        metodo.name == "getSigningConfig" && metodo.parameterCount == 0
                    } ?: throw GradleException(
                        "sin getter de firma en la API de variantes de AGP"
                    )
                    val leido = getter.invoke(this)
                    val mismo = leido === configCapriDebug || (
                        leido != null &&
                            leido.javaClass.methods.firstOrNull {
                                it.name == "getStoreFile" && it.parameterCount == 0
                            }?.invoke(leido) == rootProject.file(capriDebugKeystore) &&
                            leido.javaClass.methods.firstOrNull {
                                it.name == "getKeyAlias" && it.parameterCount == 0
                            }?.invoke(leido) == capriDebugKeyAlias
                        )
                    if (!mismo) {
                        throw GradleException(
                            "la lectura de vuelta no confirma la identidad asociada"
                        )
                    }
                } catch (e: Exception) {
                    errorAsociacionCapriDebug =
                        "9.9D: no se pudo asociar la firma persistente a " +
                            "internalDebug (${e.javaClass.simpleName}: ${e.message})"
                }
            }
        }
    }

    // ETAPA 9.9D-REF (M-2) — validación diferida y acotada: solo cuando
    // la ejecución va a firmar internalDebug (tareas de empaquetado,
    // firma, validación de firma, instalación o bundle de esa variante).
    gradle.taskGraph.whenReady(Action<TaskExecutionGraph> {
        val grafo: TaskExecutionGraph = this
        val firmaraInternalDebug = grafo.allTasks.any { tarea: org.gradle.api.Task ->
            Regex("^(package|validateSigning|sign|assemble|bundle|install).*InternalDebug$")
                .matches(tarea.name)
        }
        if (firmaraInternalDebug) {
            errorAsociacionCapriDebug?.let { throw GradleException(it) }
            if (capriDebugAlguno && !capriDebugCompleto) {
                throw GradleException(
                    "9.9D: configuración de firma DEBUG persistente incompleta: se " +
                        "requieren las cinco propiedades capriDebug* a la vez. No se " +
                        "firma con identidades implícitas."
                )
            }
            if (capriDebugCompleto) {
                val archivoCapriDebug = rootProject.file(capriDebugKeystore)
                if (!archivoCapriDebug.isFile) {
                    throw GradleException(
                        "9.9D: el keystore DEBUG persistente no está disponible en la ruta indicada"
                    )
                }
                val ksCapriDebug = cargarKeystoreCapri(archivoCapriDebug, capriDebugStorePassword)
                val huellaCapriDebug = huellaCertificadoSha256(ksCapriDebug, capriDebugKeyAlias)
                if (huellaCapriDebug != capriDebugCertSha256) {
                    throw GradleException(
                        "9.9D: la huella del certificado no coincide con la esperada " +
                            "(esperada=$capriDebugCertSha256, obtenida=$huellaCapriDebug). " +
                            "Se detiene antes de firmar."
                    )
                }
                if (!ksCapriDebug.isKeyEntry(capriDebugKeyAlias)) {
                    throw GradleException(
                        "9.9D: el alias indicado no contiene una entrada de clave privada"
                    )
                }
                try {
                    ksCapriDebug.getKey(capriDebugKeyAlias, capriDebugKeyPassword.toCharArray())
                } catch (e: Exception) {
                    throw GradleException(
                        "9.9D: la llave privada no está disponible (¿contraseña de clave?)"
                    )
                }
            }
        }
    })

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
