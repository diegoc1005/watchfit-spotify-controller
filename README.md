# WatchFit Spotify Controller (v1)

Controlador personal de Spotify para **Huawei Watch Fit 5** (Lite Wearable) + **Android Companion** (Samsung A56).

## Estructura del proyecto

- [`docs/protocol.md`](docs/protocol.md) — Contrato de mensajes JSON entre el reloj y el teléfono.
- `android-companion/` — App Android (Kotlin) con **Spotify Web API (OAuth 2.0 PKCE)** y puente **HUAWEI Wear Engine**.
- `watch-app/` — App Lite Wearable (HarmonyOS JS/HML/CSS) diseñada para la pantalla rectangular del Watch Fit 5.

---

## Paso 1: Probar Spotify en tu Samsung A56 (sin esperar aprobación de Huawei)

1. Abre `android-companion/local.properties` y pega tu **Client ID** de Spotify:
   ```properties
   sdk.dir=C\:\\Users\\puful\\AppData\\Local\\Android\\Sdk
   SPOTIFY_CLIENT_ID=TU_CLIENT_ID_AQUI
   ```
2. Abre la carpeta `android-companion/` en **Android Studio**.
3. Conecta tu Samsung A56 por USB (con *Depuración USB* activada) y ejecuta la app (**Run ▶**).
4. Toca **"Conectar con Spotify"**, inicia sesión y prueba los botones locales (*Prev / Play-Pause / Next / Vol- / Vol+*).

---

## Paso 2: Configurar Huawei Wear Engine (cuando aprueben tu cuenta Huawei Developer)

1. Genera la huella **SHA-256** de tu app Android en Android Studio (*Gradle → Tasks → android → signingReport*).
2. En **AppGallery Connect**:
   - Crea un proyecto y agrega tu app Android con package name `com.watchfit.spotifycontroller` y su **SHA-256**.
   - Solicita acceso al servicio **Wear Engine** (permisos `DEVICE_MANAGER` y `WEAR_USER_STATUS` / P2P).
3. En `watch-app/entry/src/main/js/default/common/wearengine_client.js` y `watch-app/entry/src/main/config.json`, reemplaza `YOUR_ANDROID_SHA256_FINGERPRINT` por tu huella SHA-256 (sin dos puntos `:`, en mayúsculas).
4. En `android-companion/app/src/main/java/com/watchfit/spotifycontroller/wear/WearEngineBridge.kt`, reemplaza `WATCH_FINGERPRINT` por la huella del certificado con el que firmes el `.hap` del reloj.

---

## Paso 3: Compilar e instalar en el Huawei Watch Fit 5

1. Abre **DevEco Studio** y crea/importa el proyecto Lite Wearable usando los archivos de `watch-app/`.
2. Previsualiza la interfaz con **Previewer** (resolución rectangular Watch Fit).
3. Firma y compila el `.hap` de depuración y pásalo a tu Samsung A56 para instalarlo con **DevEco Assistant** + **Huawei Health**.
