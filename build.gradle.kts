import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.10.2"
}

group = "dev.eandrade"
version = "1.0.1"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    testImplementation("junit:junit:4.13.2")
    intellijPlatform {
        // Compila contra IntelliJ IDEA; el .zip resultante funciona tambien en WebStorm.
        create(IntelliJPlatformType.IntellijIdeaCommunity, "2025.2")
    }
}

kotlin { jvmToolchain(21) }

intellijPlatform {
    buildSearchableOptions = false
    publishing {
        token = providers.gradleProperty("intellijPlatformPublishingToken")
    }
    pluginConfiguration {
        description = "Monitorea CPU, RAM, red y GPU AMD, Intel y NVIDIA en IDEs IntelliJ; muestra cuotas semanales de Claude Code, Codex y Antigravity y modelos locales de Ollama. Red y GPU están implementadas actualmente para Linux."
        changeNotes = """
            <h3>Novedades de la versión 1.0.1</h3>
            <ul>
              <li>Indicadores y tooltips independientes para Claude Code, Codex, Antigravity y Ollama, con iconos de marca y estados visuales.</li>
              <li>Los anillos muestran el consumo diario o de la ventana corta; si esa ventana no está disponible, usan el porcentaje semanal. Los tooltips muestran cuota semanal restante y reinicio.</li>
              <li>Lectura de Codex mediante su CLI local, consulta de cuota de Antigravity mediante su CLI y detección de modelos Ollama.</li>
              <li>Se agrupan CPU, RAM, GPU y red a un lado de la barra, separados de los indicadores de IA.</li>
            </ul>
            <h3>Limitaciones conocidas</h3>
            <ul>
              <li>Windows y macOS no tienen todavía métricas nativas de red y GPU, y no se validaron en esta versión.</li>
              <li>Codex requiere CLI instalado y autenticado; no lee la sesión de Codex Desktop.</li>
              <li>Claude depende de que Claude Code actualice los datos de status line; Antigravity requiere su CLI autenticado para consultar la cuota en reposo.</li>
            </ul>
        """.trimIndent()
        ideaVersion { sinceBuild = "252" }
    }
}
