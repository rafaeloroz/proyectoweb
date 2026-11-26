# Escudo — bloqueador de anuncios y de apps instaladas en segundo plano (Android)

App Android (Kotlin, sin dependencias externas) con dos funciones:

## 1. Bloqueador de anuncios
- Crea una **VPN local** (no envía tu tráfico a ningún servidor) que solo intercepta las consultas DNS.
- Los dominios de publicidad y rastreo se responden con `0.0.0.0`, así los anuncios no cargan en apps ni navegadores.
- Incluye ~81.000 dominios (lista [StevenBlack/hosts](https://github.com/StevenBlack/hosts), MIT) + dominios de SDKs de anuncios móviles.
- Botón para descargar la lista actualizada.
- Se reactiva solo al reiniciar el teléfono.

**Limitaciones:** los anuncios de YouTube y algunos de Facebook/Instagram salen del mismo servidor que el contenido, así que no se pueden bloquear por DNS. Si tienes "DNS privado" activado en Ajustes → Red, ponlo en "Desactivado" o "Automático". Si Chrome usa "DNS seguro", desactívalo en Chrome → Configuración → Privacidad.

## 2. Apps instaladas en segundo plano
- Analiza todas tus apps y marca como **sospechosas** las que:
  - fueron instaladas por servicios conocidos de instalación silenciosa (Digital Turbine / DT Ignite, AppCloud / Aura de ironSource, Facebook App Manager, MIUI MSA, etc.);
  - no tienen instalador registrado;
  - fueron instaladas por algo que no es una tienda de apps.
- Muestra las apps **nuevas** desde tu última revisión.
- Botón **Desinstalar** para cada app.
- Con el interruptor de vigilancia activado, te llega una **notificación al instante** cuando se instala una app, con botón para desinstalarla.
- Para los servicios del sistema que instalan apps (no se pueden desinstalar sin root): botón **Desactivar** (abre Ajustes) y **Copiar ADB** para quitarlo desde un PC con `adb shell pm uninstall --user 0 <paquete>`.

> Android no permite que una app normal desinstale otras sin confirmación; por eso siempre aparece el diálogo del sistema.

## Cómo obtener el APK
Cada `push` compila el APK con GitHub Actions:
- **Releases** del repositorio → descarga `Escudo.apk` desde el móvil, o
- pestaña **Actions** → última ejecución → artefacto `Escudo-apk`.

Instálalo permitiendo "instalar apps de origen desconocido".

## Compilar en tu PC
Requiere Android SDK (API 35) y JDK 17:
```
./gradlew assembleDebug
```
El APK queda en `app/build/outputs/apk/debug/app-debug.apk`.
