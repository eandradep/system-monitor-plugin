# Changelog

## 1.0.3

### Recursos y sensores

- Abre **Recursos** desde los medidores de la barra de estado. Consulta el resumen del equipo y las gráficas de CPU, RAM, GPU, VRAM y red durante uno o cinco minutos.
- Pausa la vista sin interrumpir el muestreo y pasa el cursor sobre las gráficas para consultar valores históricos. CPU y RAM incluyen medias y picos.
- Consulta las temperaturas de CPU y GPU y las RPM de la placa cuando el hardware las expone. Los ventiladores se agrupan al pie del panel. La velocidad de la GPU conserva la unidad del controlador.

### Modelos de IA e idioma

- Los iconos de IA abren una tabla de Claude Code, Codex y Antigravity con consumo, cuota restante, tiempo hasta el reinicio y hora local de renovación.
- Ollama distingue modelos instalados y cargados. Muestra tamaño en disco, procesador y contexto en tokens cuando están disponibles.
- El panel y los indicadores usan español si el IDE está en español e inglés en los demás casos.

### Compatibilidad

- Se añade tráfico de red mediante PowerShell en Windows y netstat en macOS. NVIDIA usa nvidia-smi donde el controlador lo ofrece.
- Windows puede leer CPU y ventiladores de LibreHardwareMonitor u OpenHardwareMonitor. macOS admite sensores compatibles mediante osx-cpu-temp e iStats. Linux utiliza hwmon y zonas térmicas de sysfs.
- Las pruebas físicas se realizaron en Linux. Windows y macOS se comprobaron con datos simulados y requieren validación en equipos reales.

## 1.0.2 — 2026-12-02

### Novedades

- Añade indicadores individuales para Claude Code, Codex, Antigravity y Ollama, con iconos de marca, estados en gris/color y tooltips limitados al proveedor correspondiente.
- Muestra el uso diario o de la ventana corta en los anillos de Claude, Codex y Antigravity; cuando la fuente solo ofrece una ventana semanal, usa ese porcentaje como respaldo. Los tooltips muestran la cuota semanal restante y el reinicio.
- Consulta Codex mediante `codex app-server` cada 60 segundos, Antigravity mediante `agy -p /usage` cada cinco minutos y Ollama mediante `ollama list` cada 30 segundos.
- Añade un puente de status line para Antigravity que conserva localmente solo los datos de cuota necesarios. Claude conserva su puente de status line existente.
- Agrupa CPU, RAM y GPU junto a la gráfica de red, separados de los indicadores de IA.
- Mantiene CPU y RAM disponibles mediante la fuente portable del JDK; documenta el soporte dependiente de Linux para red y GPU.

### Limitaciones conocidas

- Windows y macOS todavía no tienen proveedores de métricas de red y GPU; esta versión no se ha validado en esos sistemas.
- La lectura de Codex requiere el CLI instalado y autenticado. No consulta una sesión de Codex Desktop por sí sola.
- Claude necesita que su status line entregue datos de cuota; estos pueden no aparecer hasta que Claude Code actualice el status line.
- La consulta pasiva de Antigravity requiere su CLI autenticado. No hay integración pasiva equivalente implementada para la aplicación de escritorio.
- Ollama se detecta mediante el comando local `ollama`; la lista de modelos requiere que ese comando pueda consultar el servicio.

### Verificación

- `./gradlew test buildPlugin`
- `PYTHONDONTWRITEBYTECODE=1 python3 -m unittest scripts.test_antigravity_usage_statusline`
- `git diff --check`
