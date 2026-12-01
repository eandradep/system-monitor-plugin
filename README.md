# 🖥️ System Monitor Gauges

<p align="center">
  <img alt="Linux" src="https://img.shields.io/badge/Linux-supported-FCC624?logo=linux&logoColor=111111">
  <img alt="Kotlin" src="https://img.shields.io/badge/Kotlin-2.1.20-7F52FF?logo=kotlin&logoColor=white">
  <img alt="IntelliJ Platform" src="https://img.shields.io/badge/IntelliJ%20Platform-2025.2-000000?logo=intellijidea&logoColor=white">
  <img alt="Gradle" src="https://img.shields.io/badge/Gradle-wrapper-02303A?logo=gradle&logoColor=white">
</p>

Plugin para IntelliJ IDEA y WebStorm que muestra el uso del equipo mientras trabajas: CPU, memoria, tráfico de red y una gráfica independiente por cada GPU detectada, integrada o dedicada.

> **Estado:** prototipo en desarrollo. La implementación y las fuentes de métricas actuales están orientadas a Linux.

## ✨ Funciones

- **CPU y RAM:** anillos compactos en la barra de estado.
- **GPU:** un anillo por dispositivo AMD, Intel o NVIDIA; cada tarjeta incluye uso y, cuando el controlador lo expone, memoria gráfica.
- **Red:** mini gráfica de descarga y subida en la barra de estado, con valores de velocidad.
- **Claude Code:** anillo con el porcentaje usado y tooltip con el uso disponible en ventanas de 5 horas y 7 días. Requiere activar el puente de status line incluido.
- **System Monitor:** ventana de herramientas anclada abajo con tarjetas de CPU, memoria, red e información ampliada por GPU.
- **Actualización periódica:** lecturas cada dos segundos; los datos no disponibles se muestran como n/d.

Haz clic en los medidores de la barra de estado para abrir **System Monitor**. Si el equipo no tiene una GPU compatible, el plugin oculta los anillos y la sección GPU.

## 🧩 Fuentes de métricas

| Recurso | Fuente | Notas |
| --- | --- | --- |
| CPU | <code>OperatingSystemMXBean</code> | Carga reciente del sistema; la primera lectura puede no estar disponible. |
| RAM | <code>/proc/meminfo</code> | Calcula memoria usada a partir de <code>MemTotal</code> y <code>MemAvailable</code>. |
| Red | <code>/proc/net/dev</code> | Agrega interfaces distintas de <code>lo</code>; muestra RX (descarga) y TX (subida). |
| AMD | <code>/sys/class/drm/card*/device/</code> | Usa métricas del controlador <code>amdgpu</code>; también incluye GPU integrada AMD. |
| Intel | <code>intel_gpu_top</code> | Instala <code>intel-gpu-tools</code>; los contadores pueden depender de permisos del sistema. |
| NVIDIA | <code>nvidia-smi</code> | Requiere el controlador NVIDIA y que <code>nvidia-smi</code> esté en el PATH. |

Si el proveedor de una GPU no puede leer el uso o la memoria, el dispositivo puede aparecer con sus métricas como n/d.

## 🚀 Probar en un IDE

Requisitos: Linux, JDK 21 y un IDE compatible con IntelliJ Platform 2025.2 o posterior.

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

El puente guarda solo `rate_limits.five_hour` y `rate_limits.seven_day` en `~/.cache/system-monitor/claude-usage.json`. El anillo representa el uso de la ventana de 5 horas cuando está disponible, y el tooltip muestra uso y porcentaje restante para ambas ventanas. Claude puede tardar en enviar estos campos hasta completar una respuesta; mientras no haya datos, el medidor muestra `--`.

## 📦 Instalar el paquete

Genera el ZIP:

~~~bash
./gradlew buildPlugin
~~~

En IntelliJ IDEA o WebStorm abre **Settings → Plugins → ⚙ → Install Plugin from Disk…**, selecciona <code>build/distributions/system-monitor-plugin-1.0.1.zip</code> y reinicia el IDE si lo solicita.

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

## 🗺️ Alcance actual

El objetivo inmediato es validar la experiencia en Linux y mejorar progresivamente **System Monitor**. El soporte para Windows y macOS, configuraciones avanzadas y más detalles de métricas quedan para futuras iteraciones.
