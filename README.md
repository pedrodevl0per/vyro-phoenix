# VYRO Phoenix

¡VYRO Phoenix está aquí!

Beta of Vyro in a new system!

App de Android de realidad mixta para visor VR Box. Rewrite nativo en Kotlin + OpenGL ES + CameraX + SensorManager + MediaPipe Android + Shizuku.

## Versión
App nueva (`com.vyro.phoenix`), no hace falta desinstalar VYRO Official (`com.vyro`).

## Requisitos
- Android 8.0+ (minSdk 26)
- 3 GB RAM mínimo, 4 GB recomendado
- WebView actualizado (para iframes de YouTube/Spotify/Wiki/Mapas)
- Cámara trasera
- Giroscopio recomendado (sin giroscopio usa flujo óptico de cámara)
- Internet para YouTube, Spotify, Wiki, Mapas y modelos MediaPipe
- Shizuku opcional (requiere ADB o root)

## Qué cambia respecto a VYRO Official
- **Nativo**: Kotlin + OpenGL ES en vez de WebView + canvas.
- **Cámara**: CameraX directo, no se congela al minimizar.
- **Giroscopio**: SensorManager con TYPE_ROTATION_VECTOR, sin latencia de `deviceorientation`.
- **HUD derecho**: Android Views encima del GLSurfaceView, siempre legible.
- **Piso automático**: raycast al plano a `-camH`, sin escaneo manual.
- **MediaPipe nativo**: manos y objetos en hilo aparte.
- **Firma**: nueva (`vyro_phoenix.jks`), repo nuevo.
- **applicationId**: `com.vyro.phoenix` (app nueva, no hace falta desinstalar `com.vyro`).
- **Rendimiento**: Rendimiento mejor a comparación con VYRO Official.

<img width="2000" height="1064" alt="powered" src="https://github.com/user-attachments/assets/30600880-b9dd-4357-a0fc-c7e8540d80ce" />
