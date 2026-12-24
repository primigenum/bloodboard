# AGENTS.md — BloodBoard (app Android)

## Contexto

BloodBoard es un IME Android nativo (Kotlin/Java, sin AndroidX ni Compose) con
prediccion y autocorreccion multiidioma (ES/EN/RU). El motor vive en el repositorio
hermano `primigenum/bloodboard-core` (lenguaje Blood) y los diccionarios son packs
externos al APK. La app no tiene permiso `INTERNET` ni codigo de red; los packs se
descargan con el navegador y se importan por SAF con verificacion de tamano y
SHA-256 contra el catalogo embebido.

Identidad: `primigenum.blood.keyboard`, servicio
`primigenum.blood.keyboard/.TecladoBloodService`, `versionName 0.1.10-blood`,
`versionCode 11`, `minSdk 28`, `targetSdk 35`, release `arm64-v8a`.

## Estructura

- `app/src/main/java/primigenum/blood/keyboard/`: `TecladoBloodService` (IME),
  `BloodKeyboardView` (dibujo y gestos), `KeyboardModel` (layouts, acciones,
  popups), `BloodTheme`/`KeyboardSettings`, `BloodSettingsActivity`,
  `PackCatalog`/`PackImporter`/`PackStore`, `BloodEngine`/JNI, `SuggestionPolicy`,
  `CursorGesture`, `MultiTouch`.
- `app/src/main/res/`: recursos, fuentes OFL y `xml/method.xml`.
- `app/src/main/jniLibs/`: binarios prebuilt (`libteclado_blood.so`, `libblood_jni.so`).
- `app/src/main/assets/`: `catalog.json` y `licenses/`.
- `app/src/debug/`: `DebugActivity` y stub x86_64 del motor (solo debug).
- `app/src/test/`: tests JVM (JUnit 4); 16 suites, 229 tests por variante.
- `jni/`: `blood_jni.c`, `teclado_blood.h` y `Android.mk` para reconstruir
  `libblood_jni.so` a mano con el NDK (Gradle no compila codigo nativo).
- Documentacion: `README.md` (instalacion, uso, licencias), `NOTICE`, `LICENSE`.

El motor, formato de packs, C ABI y procedencia de datos estan en
`https://github.com/primigenum/bloodboard-core` (`PACK_FORMAT.md`, `eval/`).

## Comandos

Desde la raiz del repo (el wrapper de Gradle 8.9 esta incluido):

```sh
./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest --offline --console=plain
./gradlew :app:assembleDebug --offline --console=plain
./gradlew :app:assembleRelease --offline --console=plain   # exige firma del mantenedor
```

- La primera build necesita red para bajar AGP 8.7.3, Kotlin 2.4.0 y JUnit; despues
  `--offline` funciona.
- `assembleRelease` exige las 4 propiedades de firma (`claviaturaStoreFile`,
  `claviaturaStorePassword`, `claviaturaKeyAlias`, `claviaturaKeyPassword` en
  `~/.gradle/gradle.properties`); sin ellas falla a proposito. No hay keystore ni
  contrasenas en el repo.
- SDK Android: `ANDROID_HOME`/`ANDROID_SDK_ROOT` o `local.properties` (ignorado por
  git). El CI usa JDK 17, `platforms;android-35` y `build-tools;35.0.0`.
- Emulador/debug: instala
  `app/build/outputs/apk/debug/bloodboard-0.1.10-blood-debug.apk`, activa
  `primigenum.blood.keyboard/.TecladoBloodService` con `ime enable`/`ime set` y abre
  `DebugActivity` (`am start -n primigenum.blood.keyboard/.DebugActivity`). El
  stub x86_64 no ejecuta prediccion real.
- Verificacion de APK: `aapt2 dump permissions` (solo
  `package: primigenum.blood.keyboard`), `aapt2 dump badging`,
  `apksigner verify --min-sdk-version 26 --verbose`, `zipalign -c -P 16 4`.
- El repo core se valida con Bun: `bun scripts/validate_packs.ts` (manifiestos,
  hashes de payloads y zips publicados).

## Reglas

- **Privacidad**: 0 permisos, sin `INTERNET` ni codigo de red, sin telemetria ni
  logs de texto. Cualquier cambio que anada permisos o red esta prohibido.
- **Dependencias**: sin AndroidX/Compose; solo Kotlin/Java y JUnit 4 para tests.
  No anadir dependencias sin justificarlo.
- **No tocar el core al cambiar la app**: la app consume el C ABI y el formato de
  packs documentados en `bloodboard-core`; los cambios de motor van en su repo.
- **Packs**: no incrustar diccionarios en el APK; el import SAF valida tamano,
  SHA-256 y estructura del zip contra el catalogo y conserva el pack previo si
  falla. El `catalog.json` de la app debe ser identico al del core.
- **Logica pura testeable**: layouts, temas, politica de sugerencias, gestos,
  cursor, multitouch y popups se extraen a clases Kotlin sin Android y se cubren
  con tests JVM. Un fallo de logica no trivial lleva test. No tests de logs.
- **Sin secretos**: nunca subas keystore, contrasenas, `~/.gradle/gradle.properties`,
  `local.properties`, builds (`build/`, `app/build/`, `.gradle/`, `.kotlin/`),
  APKs firmados ni temporales.
- **Idioma/estilo**: codigo y comentarios en ingles; los comentarios explican el
  porque o invariantes, no cronicas de tareas. UI en espanol (strings.xml).
- **Licencias**: cualquier fuente, dato o codigo de terceros debe llevar su
  licencia en `NOTICE` y en `app/src/main/assets/licenses/`; el codigo propio es
  MIT-0.
- **Antes de publicar**: tests debug+release verdes, build reproducible en copia
  limpia, 0 permisos, badging correcto, apksigner v2/v3, zipalign, `unzip -l` sin
  packs, y no alterar el APK aprobado (se firma fuera del repo).
