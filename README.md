# Visor HDMI

Visor HDMI permite usar un monitor conectado a un teléfono Android para ver la pantalla de un PC Windows por red local o abrir un escritorio con las aplicaciones del teléfono. El teléfono también sirve como touchpad y teclado del escritorio.

## Qué incluye

- Detección del servidor en la red local y conexión con un PIN temporal de seis dígitos.
- Video de Windows con resolución y cuadros por segundo configurables. La transmisión actual lleva video.
- Escritorio Android con fondo configurable, barra de tareas, accesos y estado de audio, conexión y batería.
- Menú contextual de las aplicaciones de la barra con clic derecho o pulsación larga.
- Controles opcionales para minimizar, ampliar, restaurar y cerrar tareas en el monitor mediante Shizuku.

## Requisitos

- PC con Windows, PowerShell 7 y Python 3.11 o posterior con Pillow.
- Android ARM64 con salida de video a un monitor. El escritorio y el touchpad se prueban en Android 12 o posterior. La visualización de video requiere Android 9 o posterior.
- Para transmitir desde el PC, ambos dispositivos deben estar en la misma red de confianza. El transporte usa HTTP local. No expongas sus puertos a Internet.

## Transmitir desde Windows

```powershell
python -m pip install -r requirements.txt
& './Visor Android/Iniciar visor.ps1'
```

Elige **Buscar de nuevo** en Visor HDMI y escribe el PIN mostrado en el PC. En equipos con varias redes, pasa `-Interfaz` con la dirección IPv4 y el prefijo de la red que comparte el teléfono. El servidor usa TCP y UDP en el puerto 8766.

La opción **Compatible** usa la captura de Windows sin DXCam. Para probar la captura por GPU, instala opcionalmente `dxcam[winrt]==0.3.0` y selecciona el adaptador en el visor.

## Usar el escritorio Android

1. Conecta el monitor y abre **Escritorio del teléfono**.
2. Activa **Control HDMI** en Accesibilidad para usar la barra sobre apps, el cursor y el touchpad.
3. Para los controles de ventana, instala e inicia [Shizuku](https://shizuku.rikka.app/guide/setup/). En el control del teléfono, pulsa **Ventanas** y autoriza Visor HDMI.
4. Usa la barra superior de una ventana o el menú de su icono. Minimizar conserva la tarea y cerrar retira esa tarea del monitor. La compatibilidad de ventanas varía según Android, el fabricante y la app.

## Compilar el APK

En Windows instala un JDK con `javac` disponible y el SDK de Android con `platforms;android-36`, `build-tools;36.0.0` y `ndk;28.2.13676358`. Configura `ANDROID_SDK_ROOT` si el SDK está en una ubicación distinta a la predeterminada. Instala también Rust y añade el objetivo Android ARM64.

```powershell
rustup target add aarch64-linux-android
& './Visor Android/Compilar.ps1'
```

El script usa la llave de desarrollo de Android en `~/.android/debug.keystore`. Android Studio puede generarla al compilar un APK de desarrollo. El resultado local se guarda en `Visor Android/Visor-HDMI.apk`. El script verifica las dependencias descargadas y la firma del APK generado.

## Contribuir

Abre un issue para proponer una mejora o describir un fallo, con la versión de Android, fabricante, tipo de monitor y pasos para reproducirlo. Omite PIN, direcciones de red, capturas privadas y registros completos del teléfono. Para un PR, compila el APK y describe qué probaste y en qué equipo.

El cliente Android integra Java para la interfaz y las APIs del sistema, Rust para las reglas de geometría de ventanas y barra, y Python para la captura en Windows. El código propio se publica con [licencia MIT](LICENSE). Los recursos Solar y Lucide conservan sus [atribuciones](<Visor Android/res/raw>).
