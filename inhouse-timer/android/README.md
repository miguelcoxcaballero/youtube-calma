# Inhouse Timer para Android

Crono 50/50: el tiempo **fuera** suma en sentido horario (rojo) y el **estudio** resta
en sentido antihorario (azul cuando vas por delante). El saldo es el de hoy y vuelve a
cero a las 00:00; cada día queda en el calendario.

## Cómo está hecha

- **Interfaz**: `app/src/main/assets/web/index.html`, empaquetada en la APK y servida
  desde el propio origen de la app con `WebViewAssetLoader`
  (`https://appassets.androidplatform.net/assets/web/`). En un navegador normal la misma
  página funciona como demo con datos de ejemplo.
- **Puente**: `WebMessageListener` «InhouseTimer», solo para ese origen y el marco
  principal (nunca `addJavascriptInterface`).
  - página → app: `hello`, `save {state}`, `ready`, `updates`.
  - app → página: `state {state}`, `version {version}`.
- **Estado** (`TimerState`, `TimerStore`): un JSON en `SharedPreferences` que
  comparten la app, el widget y la notificación:
  `{v:3, entries:[{id,kind,label,sec,at,manual}], run:{kind,label,started}|null, screenOff}`.
  El tiempo se calcula siempre a partir de marcas de tiempo, así que nada se pierde si
  Android para la app. Un crono que cruza la medianoche se parte en dos días igual en
  Java (`TimerState.normalize`) y en la página (`Core.normalize`).
- **Pantalla apagada** (`TimerService`): servicio en primer plano (`specialUse`) con
  una notificación fija en el color del saldo, el crono en directo y los botones
  Fuera · Pausa · Estudiar. Avisa al llegar al 50/50. Se puede desactivar en el menú.
- **Widget** (`TimerWidget`): redimensionable, con el crono en directo:
  - 2×1: tiempo y un botón;
  - 4×1: tiempo y Fuera · Pausa · Estudiar;
  - 2×2 o mayor: estado, tiempo grande, totales de hoy y los tres botones (con texto
    si cabe).
- **Alarmas**: `AlarmManager` refresca widget y notificación al cruzar cero y a
  medianoche; `SystemReceiver` lo repone tras reiniciar o cambiar la hora.

## Actualizaciones

Inhouse services updater (`UPDATER.md`, `vendor/inhouse-services-updater/`). El
instalador está **congelado**: lee `vendor/inhouse-services-updater/FROZEN_INSTALLER.md`
antes de tocar nada del actualizador. Menú → «Actualizaciones» abre sus ajustes.

## Firma

- Las APK se firman con **la clave permanente de Inhouse** (certificado SHA-256
  `7133a4b3e4b9f9c4d2fbbd38b7dd2d44c7b8d0d7d16568bfe3da74a09e7887b6`, SHA-1
  `3dbeba8c6210b9003221dbdd0f459469d1896b76`).
- La clave está solo en el secreto `EJEMPLO` de `youtube-calma` e `ig-calma`; este
  repositorio no firma. El workflow **Sign Inhouse Timer** de `youtube-calma` compila
  el commit exacto, lo firma y lo deja como prerelease `timer-signed-<versión>-<sha>`.
- Nunca cambies `applicationId` (`com.inhouse.timer`) ni la clave: las apps instaladas
  solo se actualizan desde el mismo paquete y la misma firma.

## Publicar una versión

1. Sube `versionCode` y `versionName` en `app/build.gradle.kts` (el `versionCode`
   siempre crece, en A y en B).
2. Con el commit en `main`, ejecuta **Sign Inhouse Timer** en `youtube-calma` con ese
   SHA.
3. Ejecuta **Android app** aquí con «publish» y un cambio corto (2–10 palabras). Publica
   la release `android-v<versión>` y, tras comprobar la descarga pública, la añade al
   canal **A**. **B** solo con petición expresa del usuario.

## Compilar en local

```
export ANDROID_HOME=/ruta/al/sdk
cd android && ./gradlew assembleDebug
```
