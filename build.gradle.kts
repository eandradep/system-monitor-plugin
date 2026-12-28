import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.10.2"
}

group = "dev.eandrade"
version = "1.0.2"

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
        description = "Monitorea CPU y RAM en Linux, Windows y macOS, además de tráfico de red y GPU compatibles por sistema; muestra cuotas de Claude Code, Codex y Antigravity y modelos locales de Ollama."
        changeNotes = """
            <h3>Novedades de la versión 1.0.2</h3>
            <ul>
              <li>Indicadores y tooltips independientes para Claude Code, Codex, Antigravity y Ollama, con iconos de marca y estados visuales.</li>
              <li>Los anillos muestran el consumo diario o de la ventana corta; si esa ventana no está disponible, usan el porcentaje semanal. Los tooltips muestran cuota semanal restante y reinicio.</li>
              <li>Lectura de Codex mediante su CLI local, consulta de cuota de Antigravity mediante su CLI y detección de modelos Ollama.</li>
              <li>Se agrupan CPU, RAM, GPU y red a un lado de la barra, separados de los indicadores de IA.</li>
            </ul>
            <h3>Limitaciones conocidas</h3>
            <ul>
              <li>Red usa PowerShell en Windows y netstat en macOS. GPU en ambos sistemas requiere nvidia-smi; AMD e Intel continúan soportadas mediante sus proveedores Linux.</li>
              <li>Windows y macOS requieren validación manual en sus IDEs objetivo antes de publicar.</li>
              <li>Codex requiere CLI instalado y autenticado; no lee la sesión de Codex Desktop.</li>
              <li>Claude depende de que Claude Code actualice los datos de status line; Antigravity requiere su CLI autenticado para consultar la cuota en reposo.</li>
            </ul>
        """.trimIndent()
        ideaVersion { sinceBuild = "252" }
    }
}
