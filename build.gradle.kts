import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.1.20"
    id("org.jetbrains.intellij.platform") version "2.10.2"
}

group = "dev.eandrade"
version = "1.0.3"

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
        description = """
            <p>Monitor CPU, RAM, GPU activity and network traffic in the status bar of IntelliJ-based IDEs.
            Click a gauge to open <b>System Monitor</b> or click an AI provider icon to inspect usage limits and local models.</p>
            <h3>Resources</h3>
            <ul>
              <li>See your OS, processor, thread count, memory and detected GPUs next to Live.</li>
              <li>Compare CPU and RAM averages and peaks, GPU load and VRAM, and download and upload rates.
              Switch between one and five minutes of history, pause the view or hover over a sample for exact readings.</li>
              <li>Check CPU and GPU temperatures, GPU fan speed and motherboard fan RPM where sensors are available.</li>
            </ul>
            <h3>AI models</h3>
            <p>Compare used and remaining quotas, time to reset and local reset times for Claude Code, Codex and Antigravity.
            See which Ollama models are loaded, their disk size, CPU/GPU allocation and context size in tokens.</p>
            <p>AI integrations are optional. Claude Code needs its status line bridge. Codex and Antigravity use signed-in
            local CLIs. Ollama needs its CLI and running service. These integrations periodically query the configured tools.</p>
            <h3>Platform support</h3>
            <p>Linux uses kernel sensors. Windows uses PowerShell and can read sensors from LibreHardwareMonitor
            or OpenHardwareMonitor. On compatible Macs, osx-cpu-temp and iStats provide optional readings.
            NVIDIA metrics require nvidia-smi. Hardware, drivers and permissions determine which readings appear.</p>
            <h3>Español</h3>
            <p>Consulta CPU, RAM, GPU y tráfico de red en la barra de estado. Pulsa un medidor para abrir
            <b>Recursos</b>, ver el resumen del equipo, pausar el historial de uno o cinco minutos y revisar
            temperaturas, memoria gráfica y ventiladores compatibles.</p>
            <p>Pulsa un icono de IA para consultar las cuotas, el tiempo restante y la hora local de renovación de
            Claude Code, Codex y Antigravity. Ollama muestra los modelos instalados y cargados, el espacio en disco,
            el reparto entre CPU y GPU y el contexto en tokens. Las integraciones son opcionales y dependen de las
            herramientas locales. La interfaz se muestra en español o inglés según el idioma del IDE.</p>
        """.trimIndent()
        changeNotes = """
            <h3>1.0.3 — Resources and AI models</h3>
            <ul>
              <li>Open live charts from the status bar. Inspect one or five minutes of samples, pause the view and compare CPU, RAM, GPU, VRAM and network activity.</li>
              <li>See machine details, temperatures and fan speeds. Motherboard readings are grouped below the charts.</li>
              <li>Compare AI quotas and reset countdowns in compact rows with provider icons. Check loaded Ollama models, processor allocation and context size.</li>
              <li>Added Windows and macOS network readers, optional sensor support and an English and Spanish interface.</li>
            </ul>
            <p>Hardware testing was performed on Linux. Windows and macOS readers were tested with sample data. Sensor availability varies by device.</p>
            <h3>1.0.3 — Recursos y modelos de IA</h3>
            <ul>
              <li>Abre los gráficos desde la barra, pausa la vista y compara CPU, RAM, GPU, VRAM y red con uno o cinco minutos de historial.</li>
              <li>Consulta las características del equipo, las temperaturas y las RPM de la placa agrupadas bajo los gráficos.</li>
              <li>Compara cuotas y tiempos de renovación por proveedor y revisa los modelos cargados en Ollama, el procesador y el contexto.</li>
              <li>Nuevas lecturas de red y sensores opcionales para Windows y macOS. Interfaz en español e inglés.</li>
            </ul>
            <p>Se probó en hardware Linux y con datos de muestra de Windows y macOS. Las lecturas dependen de los sensores disponibles.</p>
        """.trimIndent()
        ideaVersion { sinceBuild = "252" }
    }
}
