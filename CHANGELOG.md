# Changelog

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
