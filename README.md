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

## 3. Detección de adware
Marca también apps que pueden **mostrarse encima de otras** (anuncios a pantalla completa), que son **administradoras del dispositivo** (para impedir que las desinstales), que **ocultan su ícono** o que se presentan como "limpiador/booster". Botón para quitarles esos permisos.

## 4. Limpiar caché
Borra la caché de **todas** las apps con la función oficial de Android 11+ (`ACTION_CLEAR_APP_CACHE`). Requiere el permiso "Acceso a todos los archivos" y muestra cuánto espacio se liberó.

## 5. Modo juego
Sin root no se puede priorizar el tráfico de un juego sobre otras apps (QoS real), pero sí:
- Wi-Fi en modo **baja latencia** (`WIFI_MODE_FULL_LOW_LATENCY`), que desactiva el ahorro de energía del Wi-Fi.
- Cierra procesos de apps en segundo plano.
- "No molestar" opcional durante la partida.
- Medición de **ping y jitter** cada 5 s en la notificación.
- Con el bloqueador activo, los anuncios dentro de los juegos tampoco cargan.

## 6. Más potencia (v3.0)
- **Protección reforzada** opcional: añade la lista HaGeZi Pro (~240.000 dominios de anuncios, adware y malware).
- **Dominios permitidos**: si algo deja de funcionar, toca un dominio en "Últimos bloqueados" para permitirlo.
- **¿Quién mostró ese anuncio?**: con "Acceso a datos de uso", muestra qué apps se abrieron en los últimos 15 min y permite desinstalarlas.
- Detecta apps que **imitan nombres del sistema** ("System Service", "System Settings"…) y apps **desactivadas por Play Protect**.
- **Siempre activo**: se reinicia solo si el sistema lo cierra (alarma de vigilancia, al cerrar recientes y al actualizar), con accesos directos a "VPN siempre activa", batería sin restricciones e inicio automático (Xiaomi, Huawei, Oppo, Vivo, Tecno/Infinix).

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
