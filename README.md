# 🖥️ System Monitor Gauges

<p style="text-align: center;">
  <img alt="Linux, Windows y macOS" src="https://img.shields.io/badge/Linux%20%7C%20Windows%20%7C%20macOS-supported-4C9A2A">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.1.20-7F52FF?logo=kotlin&logoColor=white">
  <img alt="IntelliJ Platform" src="https://img.shields.io/badge/IntelliJ%20Platform-2025.2-000000?logo=intellijidea&logoColor=white">
  <img alt="Gradle" src="https://img.shields.io/badge/Gradle-wrapper-02303A?logo=gradle&logoColor=white">
</p>

Plugin para IntelliJ IDEA y WebStorm que muestra el uso del equipo mientras trabajas: CPU, memoria, tráfico de red y una gráfica independiente por cada GPU detectada, integrada o dedicada.

> **Estado:** prototipo en desarrollo. CPU y RAM funcionan en Linux, Windows y macOS. Las métricas de red tienen proveedores nativos iniciales para los tres sistemas; las GPU AMD e Intel se detectan en Linux y NVIDIA puede leerse en cualquier sistema con `nvidia-smi` disponible. Windows y macOS aún requieren validación manual antes de publicar.

## ✨ Funciones

- **CPU y RAM:** anillos compactos en la barra de estado.
- **GPU:** un anillo por dispositivo AMD, Intel o NVIDIA; cada tarjeta incluye uso y, cuando el controlador lo expone, memoria gráfica.
- **Red:** mini gráfica de descarga y subida en la barra de estado, con valores de velocidad.
- **Claude Code, Codex y Antigravity:** los anillos representan el consumo de la ventana diaria o corta disponible y recurren al porcentaje semanal si no existe otra; el tooltip de cada indicador muestra su cuota semanal y hora de reinicio. Aparecen al detectar su instalación; quedan grises cuando todavía no hay datos de cuota y toman su color cuando estos están disponibles. Claude usa el puente status line, Codex consulta su App Server local y Antigravity consulta `agy -p /usage` cada cinco minutos.
- **Ollama:** indicador local de instalación, disponibilidad del servicio y cantidad de modelos; el tooltip lista sus nombres. Consulta `ollama list` en segundo plano cada 30 segundos.

Los indicadores de CPU, RAM, GPU y red no muestran tooltips. Ollama aparece solo cuando está instalado y su tooltip, visible únicamente sobre su indicador, lista sus modelos.
- **System Monitor:** ventana de herramientas anclada abajo con tarjetas de CPU, memoria, red e información ampliada por GPU.
- **Actualización periódica:** lecturas cada dos segundos; los datos no disponibles se muestran como n/d.

Haz clic en los medidores de la barra de estado para abrir **System Monitor**. Si el equipo no tiene una GPU compatible, el plugin oculta los anillos y la sección GPU.

## 🧩 Fuentes de métricas

| Recurso | Fuente | Notas |
| --- | --- | --- |
| CPU | <code>OperatingSystemMXBean</code> | Carga reciente del sistema; la primera lectura puede no estar disponible. |
| RAM | Linux: <code>/proc/meminfo</code>; otros sistemas: <code>OperatingSystemMXBean</code> | Calcula memoria usada a partir de <code>MemTotal</code> y <code>MemAvailable</code> en Linux. |
| Red | Linux: <code>/proc/net/dev</code>; Windows: <code>Get-NetAdapterStatistics</code> vía PowerShell; macOS: <code>netstat -ibn</code> | Calcula RX (descarga) y TX (subida) a partir de contadores acumulados. La primera lectura solo establece una base y puede mostrar cero. |
| AMD | Linux: <code>/sys/class/drm/card*/device/</code> | Usa métricas del controlador <code>amdgpu</code>; también incluye GPU integrada AMD. |
| Intel | <code>intel_gpu_top</code> | Instala <code>intel-gpu-tools</code>; los contadores pueden depender de permisos del sistema. |
| NVIDIA | <code>nvidia-smi</code> | Requiere el controlador NVIDIA y que <code>nvidia-smi</code> esté en el PATH; funciona en las plataformas donde el controlador lo instala. |
| Ollama | <code>ollama list</code> | Comprueba el daemon local y enumera los modelos instalados; si el comando no está disponible, muestra el indicador como no instalado. |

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

El plugin ejecuta `codex app-server --listen stdio://` en segundo plano y usa JSON-RPC para consultar la ventana semanal de la cuenta autenticada del CLI. No se conecta a la sesión abierta de Codex Desktop ni lee credenciales. La consulta se actualiza cada 60 segundos.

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

Genera el ZIP:

~~~bash
./gradlew buildPlugin
~~~

En IntelliJ IDEA o WebStorm abre **Settings → Plugins → ⚙ → Install Plugin from Disk…**, selecciona <code>build/distributions/system-monitor-plugin-1.0.2.zip</code> y reinicia el IDE si lo solicita.

## 🛠️ Desarrollo

~~~bash
./gradlew test        # Pruebas unitarias
./gradlew runIde      # IDE de prueba con el plugin
./gradlew buildPlugin # ZIP instalable en build/distributions/
~~~

### Estructura

~~~text
src/main/kotlin/dev/eandrade/sysmonitor/
├── MonitorWidgetFactory.kt  # Medidores de barra y ventana inferior
└── SystemStats.kt           # Recolección CPU, RAM, red y GPU
src/main/resources/META-INF/plugin.xml  # Registro del plugin y la ventana
src/test/kotlin/                         # Pruebas de métricas
~~~

El proyecto usa Kotlin, Gradle Wrapper y JDK 21. Las dependencias del IDE y la versión mínima de plataforma se configuran en <code>build.gradle.kts</code>.

## 🗺️ Preparación para publicación

Antes de publicar, ejecuta `./gradlew test buildPlugin` y valida el ZIP en IDEs sobre Windows y macOS además de Linux. Comprueba que las métricas no disponibles se representen como n/d y que el plugin arranque aunque falten PowerShell, `netstat` o `nvidia-smi`. El ZIP del plugin es multiplataforma; no incluye binarios nativos.
