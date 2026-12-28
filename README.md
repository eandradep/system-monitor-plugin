# 🖥️ System Monitor Gauges

<p style="text-align: center;">
  <img alt="Linux, Windows y macOS" src="https://img.shields.io/badge/Linux%20%7C%20Windows%20%7C%20macOS-supported-4C9A2A">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.1.20-7F52FF?logo=kotlin&logoColor=white">
  <img alt="IntelliJ Platform" src="https://img.shields.io/badge/IntelliJ%20Platform-2025.2-000000?logo=intellijidea&logoColor=white">
  <img alt="Gradle" src="https://img.shields.io/badge/Gradle-wrapper-02303A?logo=gradle&logoColor=white">
</p>

System Monitor Gauges muestra el uso de CPU, RAM, GPU y red en la barra de estado de IntelliJ IDEA y WebStorm. También permite consultar cuotas de IA y modelos locales sin salir del IDE.

## Cómo usar la versión 1.0.3

1. Haz clic en un medidor para abrir **System Monitor → Resources / Recursos**. El encabezado **Live / En vivo** resume el sistema operativo, el procesador, los hilos disponibles, la RAM que detecta la JVM y las GPU. Pasa el cursor sobre el resumen para leerlo completo.
2. Selecciona uno o cinco minutos de historial. Consulta la media y el pico de CPU y RAM, la actividad y memoria de cada GPU y las velocidades de descarga y subida. Pasa el cursor sobre una gráfica para ver la hora y los valores de la muestra. **Pause / Pausar** congela la vista mientras se siguen recogiendo datos.
3. Haz clic en un icono de IA para abrir **AI models / Modelos de IA**. Las filas de Claude Code, Codex y Antigravity muestran el consumo, la cuota restante, la cuenta regresiva y la hora local de renovación cuando el proveedor facilita esos datos. Ollama muestra los modelos instalados, su tamaño en disco y, cuando están cargados, el reparto entre CPU y GPU y el contexto en tokens.

La interfaz usa español cuando el IDE está en español e inglés en los demás casos. El plugin consulta los recursos aproximadamente cada dos segundos. Las integraciones de IA tienen intervalos propios y requieren las herramientas descritas más abajo.

Pasa el cursor sobre CPU o GPU en la barra para consultar los sensores disponibles. La temperatura aparece en la tarjeta de cada dispositivo. Las RPM de los ventiladores de placa y CPU se agrupan al pie de **Recursos** cuando hay lecturas.

> **Compatibilidad.** El panel se probó con sensores físicos en Linux. Las pruebas automatizadas cubren datos simulados de Windows y macOS. Falta verificar ambos sistemas en equipos reales. La disponibilidad de cada métrica depende del dispositivo, el controlador y los permisos.

### Temperaturas y ventiladores

- Linux usa hwmon y, para la temperatura de CPU, también zonas térmicas compatibles de sysfs. La detección usa interfaces del kernel independientes de la distribución y depende de los controladores y permisos disponibles.
- Windows consulta mediante PowerShell y CIM los sensores de CPU y ventiladores de placa publicados por LibreHardwareMonitor u OpenHardwareMonitor mientras estén en ejecución. NVIDIA usa nvidia-smi para temperatura y porcentaje del ventilador.
- macOS consulta [osx-cpu-temp](https://github.com/lavoiesl/osx-cpu-temp) e iStats si están instalados y el equipo expone sensores compatibles. La disponibilidad depende del modelo.

El plugin no instala herramientas externas. Una lectura no disponible aparece como n/d. El porcentaje del ventilador no se convierte en RPM.

## 🧩 Fuentes de métricas

| Recurso | Fuente | Notas |
| --- | --- | --- |
| CPU | <code>OperatingSystemMXBean</code> | Carga reciente del sistema; la primera lectura puede no estar disponible. |
| RAM | Linux: <code>/proc/meminfo</code>; otros sistemas: <code>OperatingSystemMXBean</code> | Calcula memoria usada a partir de <code>MemTotal</code> y <code>MemAvailable</code> en Linux. |
| Red | Linux: <code>/proc/net/dev</code>; Windows: <code>Get-NetAdapterStatistics</code> vía PowerShell; macOS: <code>netstat -ibn</code> | Calcula RX (descarga) y TX (subida) a partir de contadores acumulados. La primera lectura solo establece una base y puede mostrar cero. |
| AMD | Linux: <code>/sys/class/drm/card*/device/</code> | Usa métricas del controlador <code>amdgpu</code>; también incluye GPU integrada AMD. |
| Intel | <code>intel_gpu_top</code> | Instala <code>intel-gpu-tools</code>; los contadores pueden depender de permisos del sistema. |
| NVIDIA | <code>nvidia-smi</code> | Requiere el controlador NVIDIA y que <code>nvidia-smi</code> esté en el PATH; funciona en las plataformas donde el controlador lo instala. |
| Ollama | <code>ollama list</code> y <code>ollama ps</code> | Consulta el servicio cada 30 segundos. Si falla la consulta de procesos, conserva el inventario sin inferir qué modelos están cargados. |

Si el proveedor de una GPU no puede leer el uso o la memoria, el dispositivo puede aparecer con sus métricas como n/d.

Las fuentes dependientes del sistema se seleccionan mediante `PlatformMetricsProvider`. Las fuentes sin soporte se muestran como n/d.

## 🚀 Probar en un IDE

Requisitos: Linux, Windows o macOS, JDK 21 y un IDE compatible con IntelliJ Platform 2025.2 o posterior. Para verificar red en Windows se necesita PowerShell con `Get-NetAdapterStatistics`; en macOS, `/usr/sbin/netstat`. Los anillos de GPU NVIDIA requieren el controlador y `nvidia-smi` en PATH.

1. Clona el repositorio y entra en su directorio.
2. Ejecuta <code>./gradlew runIde</code>.
3. En la instancia de prueba, localiza los medidores en la barra de estado y haz clic para abrir **System Monitor**.
4. Para ver cambios, ejecuta una tarea que cargue CPU/GPU o genera tráfico de red y observa las gráficas durante varios segundos.

Para comprobar disponibilidad desde una terminal:

~~~bash
# NVIDIA
nvidia-smi

# Intel
intel_gpu_top

# AMD: revisa los archivos de métricas expuestos por el kernel
ls /sys/class/drm/card*/device/
~~~

La lectura Intel requiere <code>intel-gpu-tools</code> y acceso a los contadores de rendimiento. AMD depende de que el controlador <code>amdgpu</code> publique las métricas en sysfs.

### Uso de Claude Code

El plugin lee los porcentajes que Claude Code entrega a su status line y no accede a sus credenciales. Para habilitarlo, configura `~/.claude/settings.json` para ejecutar `scripts/claude-usage-statusline.py` como `statusLine.command`, usando la ruta absoluta del repositorio. Si ya tienes un status line configurado, combina ambos comandos antes de reemplazar esa configuración.

~~~json
{
  "statusLine": {
    "type": "command",
    "command": "/ruta/absoluta/system-monitor-plugin/scripts/claude-usage-statusline.py"
  }
}
~~~

El puente guarda solo `rate_limits.five_hour` y `rate_limits.seven_day` en `~/.cache/system-monitor/claude-usage.json`. El anillo muestra el porcentaje de uso de la ventana de 5 horas, o la semanal si la primera no está disponible; el tooltip muestra la cuota semanal restante y su hora de reinicio. Claude puede tardar en enviar estos campos hasta completar una respuesta; mientras no haya datos, el indicador queda gris.

### Uso de Codex

El plugin ejecuta `codex app-server --listen stdio://` en segundo plano y usa JSON-RPC para consultar las ventanas de cuota de la cuenta autenticada del CLI. No se conecta a la sesión abierta de Codex Desktop ni lee credenciales. La consulta se actualiza cada 60 segundos.

### Uso de Antigravity CLI

El plugin consulta `agy -p /usage --output-format json` cada cinco minutos; el comando consulta la cuota sin iniciar una conversación de agente. Requiere Antigravity CLI instalado y autenticado. Durante sesiones activas, el status line oficial también actualiza el caché. Si necesitas configurar ese respaldo en otra máquina, combina este bloque con los demás ajustes de `~/.gemini/antigravity-cli/settings.json`:

~~~json
{
  "statusLine": {
    "type": "command",
    "command": "/ruta/absoluta/system-monitor-plugin/scripts/antigravity-usage-statusline.py",
    "stack_with_default": true
  }
}
~~~

El puente guarda solo los buckets de cuota, saldo restante y hora de reinicio en `~/.cache/system-monitor/antigravity-usage.json`; no conserva correo, sesión ni conversación. El status line configurado está documentado para Antigravity CLI; no hay hook equivalente documentado para la aplicación de escritorio. [Documentación del status line](https://antigravity.google/docs/cli/statusline/).

## 📦 Instalar el paquete

Busca [System Monitor Gauges](https://plugins.jetbrains.com/plugin/36658-system-monitor-gauges) en **Settings → Plugins → Marketplace** y comprueba la versión disponible. Para instalar desde el código fuente, genera el ZIP con Gradle.

~~~bash
./gradlew buildPlugin
~~~

En IntelliJ IDEA o WebStorm abre **Settings → Plugins → ⚙ → Install Plugin from Disk…**, selecciona <code>build/distributions/system-monitor-plugin-1.0.3.zip</code> y reinicia el IDE si lo solicita.

## 🛠️ Desarrollo

~~~bash
./gradlew test        # Pruebas unitarias
./gradlew runIde      # IDE de prueba con el plugin
./gradlew buildPlugin # ZIP instalable en build/distributions/
~~~

### Estructura

~~~text
src/main/kotlin/dev/eandrade/sysmonitor/
├── MonitorWidgetFactory.kt  # Medidores y acceso al panel
├── MonitorDashboardPanel.kt # Recursos y resumen del equipo
├── MetricGraph.kt           # Gráficas e inspección de muestras
├── AiDashboard.kt           # Cuotas y modelos locales
└── SystemStats.kt           # Recolección CPU, RAM, red y GPU
src/main/resources/META-INF/plugin.xml  # Registro del plugin y la ventana
src/test/kotlin/                         # Pruebas de métricas
~~~

El proyecto usa Kotlin, Gradle Wrapper y JDK 21. Las dependencias del IDE y la versión mínima de plataforma se configuran en <code>build.gradle.kts</code>.

## 🗺️ Validación multiplataforma

Ejecuta `./gradlew test buildPlugin` y valida el ZIP en IDEs sobre Windows y macOS además de Linux. Comprueba que las métricas no disponibles se representen como n/d y que el plugin arranque aunque falten PowerShell, `netstat` o `nvidia-smi`. El ZIP del plugin es multiplataforma; no incluye binarios nativos.
