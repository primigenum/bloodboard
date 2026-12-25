# BloodBoard

Teclado Android ligero con prediccion y autocorreccion en espanol, ingles y ruso.
El motor de prediccion esta escrito en [Blood](https://blood-lang.org) y los
diccionarios se instalan como packs independientes: el APK base no los contiene y
la app no tiene permiso `INTERNET` ni codigo de red.

- Repositorio de la app (este): `https://github.com/primigenum/bloodboard`
- Repositorio del motor y los packs: `https://github.com/primigenum/bloodboard-core`

## Version e identidad

| Campo | Valor |
|---|---|
| Paquete | `primigenum.blood.keyboard` |
| Servicio IME | `primigenum.blood.keyboard/.TecladoBloodService` |
| Version | `0.1.12-blood` (versionCode `13`) |
| ABI de la release | `arm64-v8a` |
| Android | minSdk 28 (Android 9), targetSdk 35, compileSdk 35 |
| Permisos | ninguno (sin `INTERNET`) |
| APK release | `bloodboard-0.1.12-blood.apk`, 985653 bytes |
| SHA-256 del APK | `e3278cf47f211f2ba23f51992fe1508f2a4c2180b1ea4d206a26b333eedb8310` |
| Licencia | MIT-0 (ver `LICENSE` y `NOTICE`) |

## Descargas

La distribucion son dos releases de GitHub en `primigenum/bloodboard`. Hacen falta
dos porque las URLs de los packs llevan la version del pack y estan fijadas dentro
del catalogo embebido en el APK:

- `v0.1.0`: APK release, packs EN/RU, `catalog.json` y `SHA256SUMS`.
- `v0.2.1`: historico, pack ES 0.2.1, `catalog.json` y `SHA256SUMS`.
- `v0.2.2`: pack ES 0.2.2, `catalog.json` y `SHA256SUMS` (assets pendientes de publicar).

Paginas de release:

- `https://github.com/primigenum/bloodboard/releases/tag/v0.1.0`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.1`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.2`

### Assets de `v0.1.0`

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `bloodboard-0.1.12-blood.apk` | 985653 | `e3278cf47f211f2ba23f51992fe1508f2a4c2180b1ea4d206a26b333eedb8310` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/bloodboard-0.1.12-blood.apk` |
| `en-0.1.0.zip` | 273436 | `725286ad8c5e495677e8bd31fc8c79a66e3b5ed9f8b6178726c7f4f1de9fe1bb` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/en-0.1.0.zip` |
| `ru-0.1.0.zip` | 307024 | `ba2edc857c2357dc29684c4929e5390a5e0c701a25c58f587ec1526702007746` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/ru-0.1.0.zip` |
| `catalog.json` | 1848 | `4a12374d005debf6abb9b47a59936984b30a2f2121b71b59a018ffcd7d9bb14c` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/catalog.json` |
| `SHA256SUMS` | pendiente | pendiente de publicar | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/SHA256SUMS` |

### Assets de `v0.2.2`

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `es-0.2.2.zip` | 253027 | `54d4d16c769fd51f9895afe5a84631fa275f7042002494622bf887f271b820ee` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.2/es-0.2.2.zip` |
| `catalog.json` | 1848 | `4a12374d005debf6abb9b47a59936984b30a2f2121b71b59a018ffcd7d9bb14c` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.2/catalog.json` |
| `SHA256SUMS` | pendiente | pendiente de publicar | `https://github.com/primigenum/bloodboard/releases/download/v0.2.2/SHA256SUMS` |

`catalog.json` es el mismo fichero en los releases de assets (y el mismo que va
embebido en el APK): lista los tres packs con id, version, layout, tamano,
SHA-256, licencia y URL de descarga. La app no descarga nada: los zips se bajan
con el navegador o con `gh`/`curl` y se importan desde Ajustes. Los assets de
`v0.2.2` y la APK `0.1.12` estan pendientes de publicacion; hasta entonces sus
URLs devuelven 404.

### Verificar integridad

Con GitHub CLI (`gh` autenticado o no, los repos son publicos):

```sh
mkdir -p bloodboard-v0.1.0 bloodboard-v0.2.2
gh release download v0.1.0 -R primigenum/bloodboard -D bloodboard-v0.1.0
gh release download v0.2.2 -R primigenum/bloodboard -D bloodboard-v0.2.2
cd bloodboard-v0.1.0
sha256sum -c SHA256SUMS
cd ../bloodboard-v0.2.2
sha256sum -c SHA256SUMS
```

Salida esperada: todas las lineas indican coincidencia (en locale ingles
`OK`; en espanol `La suma coincide`):

```text
bloodboard-0.1.12-blood.apk: OK
catalog.json: OK
en-0.1.0.zip: OK
ru-0.1.0.zip: OK
catalog.json: OK
es-0.2.2.zip: OK
```

Alternativa con `curl` para un fichero concreto:

```sh
curl -fL -O https://github.com/primigenum/bloodboard/releases/download/v0.1.0/bloodboard-0.1.12-blood.apk
sha256sum bloodboard-0.1.12-blood.apk
```

El SHA-256 debe ser exactamente el de la tabla. Si no coincide, borra el fichero y
vuelve a descargarlo desde la URL del release; no lo instales.

## Instalacion con ADB

Requisito: Android 9 o superior en un dispositivo `arm64-v8a` y `adb` con el
dispositivo autorizado (`adb devices` debe mostrar `<serial> device`).

```sh
adb install -r bloodboard-0.1.12-blood.apk
# Success
adb shell ime enable primigenum.blood.keyboard/.TecladoBloodService
adb shell ime set primigenum.blood.keyboard/.TecladoBloodService
adb shell settings get secure default_input_method
# primigenum.blood.keyboard/.TecladoBloodService
```

Para llevar el pack ES al dispositivo (opcional; solo si se va a importar por el
selector de archivos del sistema):

```sh
adb push es-0.2.2.zip /sdcard/Download/es-0.2.2.zip
```

Despues abre Ajustes de BloodBoard en el teclado y elige **Importar pack** (ver
siguiente seccion). Si `adb install -r` falla con un error de firma
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), hay otra compilacion instalada con otra
clave (por ejemplo un APK debug): desinstala la anterior con
`adb uninstall primigenum.blood.keyboard` (borra ajustes y packs instalados) o instala
en un dispositivo limpio.

## Instalacion manual (personas)

1. Descarga `bloodboard-0.1.12-blood.apk` desde la pagina del release `v0.1.0`
   (`https://github.com/primigenum/bloodboard/releases/tag/v0.1.0`) en el navegador
   del movil.
2. Toca el `.apk` descargado. Si Android pide permiso para instalar apps
   desconocidas, permitelo una vez para el navegador o el gestor de archivos y
   confirma la instalacion.
3. Activa el teclado: Ajustes de Android -> Sistema -> Idiomas e introduccion de
   texto -> Teclados en pantalla -> activa **BloodBoard** y elige BloodBoard como
   teclado actual (o seleccionalo en el boton de cambiar teclado cuando aparezca
   un campo de texto).
4. Abre Ajustes de BloodBoard: manten pulsado **Intro** unos 0.5 s y toca la
   opcion **Ajustes** del popup.
5. Importa un pack: descarga en el navegador el zip que quieras
   (`es-0.2.2.zip` para espanol; `en-0.1.0.zip` o `ru-0.1.0.zip` para ingles o
   ruso), abre Ajustes de BloodBoard -> **DICCIONARIOS** -> **Importar pack** y elige
   el zip descargado en el selector de archivos del sistema. La app comprueba
   tamano y SHA-256 contra el catalogo; si no coinciden rechaza el archivo y
   conserva el pack anterior. Al terminar aparece `Pack es 0.2.2 instalado` (o el
   idioma correspondiente); si no estaba activo, pulsa **Activo** en ese pack para
   seleccionarlo.
6. Cambia de idioma con la tecla `ES`/`EN`/`RU` (si esta visible) o desde Ajustes;
   el espacio sigue mostrando el idioma activo. El pack ES es el recomendado para
   empezar.
7. Opcional: instala [Obtainium](https://github.com/ImranR98/Obtainium) en el movil
   y anade `https://github.com/primigenum/bloodboard` para seguir las releases y
   actualizar comodamente. Obtainium es una app aparte y usa red para consultar
   GitHub; BloodBoard nunca usa red. El release con la APK es `v0.1.0`.

## Uso y ajustes

- **Autocorreccion** y **Sugerencias**: se activan o desactivan en Ajustes.
- **Tecla de idioma**: muestra u oculta la tecla ES/EN/RU de la fila inferior.
- **Tema**: Blood (oscuro) o Clasico.
- **Forma de teclas**: Gota, Cuadrado o Redondo (compartida por ambos temas).
- **DICCIONARIOS**: lista los packs del catalogo, muestra `Instalado`, `No
  instalado` o `Actualizable`, permite activar, importar con el selector SAF,
  borrar el pack instalado y abrir la pagina del pack en el navegador.
- **CREDITOS Y LICENCIAS**: textos completos de las licencias incluidas.
- Mantener pulsada una letra con alternativas (por ejemplo `a`) muestra un popup
  con tildes; mantener pulsado **Intro** muestra un popup con **Ajustes**; mantener
  pulsado el espacio abre el selector de teclado; deslizar sobre el espacio mueve
  el cursor; mantener pulsado borrar repite.
- **Ajustes**: se abre solo desde el popup de **Intro** (mantener pulsado); la
  franja de sugerencias no tiene boton de engranaje y los chips usan todo el ancho.

## Privacidad

- El manifiesto no declara ningun permiso; `aapt2 dump permissions` solo muestra
  `package: primigenum.blood.keyboard`. No existe `INTERNET`, asi que el sandbox de
  Android impide cualquier conexion de red de la app.
- No hay telemetria, analitica ni informes de fallos, y el texto tecleado no sale
  del dispositivo. BloodBoard no guarda logs de lo que escribes.
- Los ajustes (`shared_prefs/bloodboard_settings.xml`) y los packs importados
  (`filesDir/teclado_blood/lang/<id>/`) son locales. `allowBackup=false`.
- La app solo abre URLs en el navegador cuando tu tocas **Pagina** o **Abrir web** en
  Ajustes. Las descargas de packs y las actualizaciones las hace tu navegador o
  Obtainium, nunca BloodBoard.

## Solucion de problemas, rollback y desactivacion

- **No aparece BloodBoard en la lista de teclados**: ejecuta
  `adb shell ime list -s`; debe incluir
  `primigenum.blood.keyboard/.TecladoBloodService`. Si no aparece, reinstala la APK.
  Si aparece pero no esta activo, activalo en Ajustes de Android -> Teclados en
  pantalla.
- **Error de firma al instalar**: hay otra compilacion con otra clave instalada
  (por ejemplo un APK debug). Desinstala la anterior
  (`adb uninstall primigenum.blood.keyboard`, borra datos y packs) o instala en un
  dispositivo limpio.
- **Aviso de instalar apps desconocidas o Play Protect**: es normal al instalar
  una APK fuera de Play; permite instalar apps desconocidas para el navegador o el
  gestor de archivos y confirma.
- **Error al importar un pack**: solo se aceptan los zips oficiales cuyo tamano y
  SHA-256 coinciden con el catalogo; descargalo de la URL exacta de la tabla
  (ES: release `v0.2.2`; EN/RU: release `v0.1.0`). Un import fallido no rompe el
  pack que ya estuviera instalado.
- **No hay sugerencias**: importa el pack ES (u otro); sin pack el teclado funciona
  para escribir pero sin sugerencias. Comprueba que **Sugerencias** esta activo y
  que hay un pack instalado en Ajustes.
- **Emulador x86_64**: la prediccion real solo funciona en `arm64-v8a`; la APK
  release es `arm64-v8a` y el emulador x86_64 usa un stub sin prediccion. Para
  desarrollo usa la APK debug.
- **Desactivar el teclado**: elige otro teclado en Ajustes de Android o ejecuta
  `adb shell ime disable primigenum.blood.keyboard/.TecladoBloodService`.
- **Rollback**: no hay version anterior publicada; las actualizaciones futuras se
  instalan con `adb install -r -d <apk-anterior>` si el versionCode es menor.
  Desinstalar (`adb uninstall primigenum.blood.keyboard`) borra ajustes y packs
  importados; avisa antes si lo haces en un dispositivo ajeno.
- **Limites conocidos**: no hay idiomas CJK (sin espacios) ni RTL; la latencia solo
  se ha medido en host x86_64, no en un dispositivo arm64 real; el teclado no
  predice en el emulador x86_64 (stub).

## Compilar desde fuente

Requisitos: JDK 17, Android SDK con `platforms;android-35` y
`build-tools;35.0.0`, y red para la primera descarga de dependencias. El wrapper de
Gradle 8.9 esta incluido.

```sh
export ANDROID_HOME=/opt/android-sdk   # o crea local.properties con sdk.dir=...
./gradlew :app:testDebugUnitTest :app:assembleDebug --console=plain
```

La primera ejecucion descarga Android Gradle Plugin 8.7.3, Kotlin 2.4.0 y JUnit
4.13.2; despues puedes anadir `--offline`. Resultado esperado: `BUILD SUCCESSFUL`,
17 suites y 250 tests por variante (los mismos en Debug y Release), y
`app/build/outputs/apk/debug/bloodboard-0.1.12-blood-debug.apk` (incluye
`arm64-v8a` y un stub x86_64 para emulador).

`assembleRelease` aplica R8 y shrink de recursos y exige la configuracion de firma
(4 propiedades de Gradle con la ruta al keystore y sus credenciales, declaradas en
`app/build.gradle.kts`; los valores viven fuera del repositorio). Sin ellas la
tarea falla a proposito para no publicar un APK sin firmar. La APK release publicada
esta firmada con v2/v3 por el mantenimiento del proyecto; no se incluye keystore ni
contrasena en el repositorio. El APK publicado corresponde a este codigo
(`versionName 0.1.12-blood`, `versionCode 13`) y se verifico reproducible byte a
byte en una copia limpia antes de publicar.

## Estructura del repositorio

```text
app/src/main/java/primigenum/blood/keyboard/   IME, vista del teclado, modelo de layout,
                                               temas, ajustes, importador de packs, JNI
app/src/main/res/                               recursos, fuentes OFL, method.xml
app/src/main/assets/catalog.json                catalogo de packs embebido
app/src/main/assets/licenses/                   textos OFL y CC BY 2.0 FR
app/src/main/jniLibs/arm64-v8a/                 libteclado_blood.so (motor) y libblood_jni.so
app/src/debug/                                  DebugActivity y stub x86_64 para emulador
app/src/test/                                   tests JVM (JUnit 4), 17 suites / 250 tests
jni/                                            blood_jni.c, teclado_blood.h y Android.mk
                                                (reconstruccion manual de libblood_jni.so con NDK)
.github/workflows/ci.yml                        tests + build debug + comprobacion de permisos
```

El motor y los datos de los packs viven en
`https://github.com/primigenum/bloodboard-core`:
[`PACK_FORMAT.md`](https://github.com/primigenum/bloodboard-core/blob/main/PACK_FORMAT.md)
documenta formato, C ABI, reglas, procedencia y limites.

## Licencias y atribuciones

- Codigo original: **MIT No Attribution (MIT-0)**, ver `LICENSE`.
- Atribuciones de terceros (Tatoeba CC BY 2.0 FR, fuentes OpenMono/Anton OFL 1.1,
  inspiracion visual en blood-lang.org MIT): ver `NOTICE` y los textos completos en
  `app/src/main/assets/licenses/`.
- Datos de diccionarios: Tatoeba contributors, CC BY 2.0 FR,
  https://tatoeba.org; BloodBoard project. Los lexicos y n-gramas curados son
  propios del proyecto.

## Para agentes

Esta seccion es un procedimiento autocontenido para agentes automatizados. No
asume que haya un dispositivo conectado ni ejecuta acciones destructivas; pide
confirmacion al usuario antes de desinstalar, desactivar o escribir en su
almacenamiento.

1. **Descargar los artefactos** en un directorio de trabajo vacio:
   `gh release download v0.1.0 -R primigenum/bloodboard -D bloodboard-v0.1.0` y
   `gh release download v0.2.2 -R primigenum/bloodboard -D bloodboard-v0.2.2`
   (los assets de `v0.2.2` estan pendientes de publicar; hasta entonces el
   comando devuelve 404).
   Si no hay `gh`, descarga con `curl -fL -O <url>` las URLs de las tablas de
   arriba. Salida esperada: los ficheros existen con los tamanos exactos de las
   tablas.
2. **Verificar integridad**: `cd bloodboard-v0.1.0 && sha256sum -c SHA256SUMS`
   (salida esperada: las cuatro lineas `OK`) y en `../bloodboard-v0.2.2` las dos
   lineas `OK`. Si algun hash falla, detente y reporta el fichero; no instales.
3. **Comprobar metadatos del APK** (opcional, sin dispositivo):
   `aapt2 dump permissions bloodboard-0.1.12-blood.apk` debe imprimir solo
   `package: primigenum.blood.keyboard`;
   `aapt2 dump badging bloodboard-0.1.12-blood.apk` debe contener
   `versionCode='13' versionName='0.1.12-blood'`, `minSdkVersion:'28'` y
   `native-code: 'arm64-v8a'`.
4. **Si hay ADB y dispositivo arm64 autorizado** (`adb devices` muestra
   `<serial> device`): instala con `adb install -r bloodboard-0.1.12-blood.apk`
   (esperado `Success`), activa y selecciona el IME con `adb shell ime enable
   primigenum.blood.keyboard/.TecladoBloodService` y `adb shell ime set
   primigenum.blood.keyboard/.TecladoBloodService`, y confirma con
   `adb shell settings get secure default_input_method` (esperado
   `primigenum.blood.keyboard/.TecladoBloodService`). Si no hay dispositivo o ADB,
   salta al paso 5.
5. **Guiar al usuario en los pasos manuales** de la seccion "Instalacion manual":
   descargar la APK, permitir instalar apps desconocidas una vez, activar
   BloodBoard en Ajustes de Android y elegir BloodBoard como teclado, importar el
   pack ES desde Ajustes de BloodBoard -> Importar pack eligiendo `es-0.2.2.zip` y
   pulsar **Activo** en ese pack si no estaba activo. Comprobacion esperada: en
   Ajustes -> DICCIONARIOS aparece `Instalado 0.2.2` para Espanol, y al escribir
   `hol` en un campo de texto aparece `hola` en la franja de sugerencias.
6. **Importar el pack en el dispositivo** (si se opta por ADB): `adb push
   es-0.2.2.zip /sdcard/Download/es-0.2.2.zip` solo con confirmacion del usuario,
   y despues seguir el paso manual de importacion. La app verifica tamano y
   SHA-256; un fallo muestra `Error: ...` y conserva el pack previo.
7. **Nunca**: no ejecutes `adb uninstall`, no desactives el IME activo, no escribas
   en almacenamiento ni cambies ajustes del usuario sin confirmacion; no intentes
   habilitar red en BloodBoard (no tiene permiso `INTERNET` ni lo necesita).

## Portfolio

### Que es y arquitectura

BloodBoard es un IME Android nativo (Kotlin/Java, sin AndroidX ni Compose) con
vista de teclado propia (`BloodKeyboardView`) y servicio de entrada
(`TecladoBloodService`). El modelo de layout, temas, multitouch con tolerancia
(slop), popups de alternativas, gesto de cursor sobre el espacio y el popup de
Ajustes al mantener Intro son logica Kotlin cubierta por tests JVM (JUnit 4).

La prediccion es un motor generico y data-driven escrito en Blood
(`teclado_blood_core`, repo `primigenum/bloodboard-core`) con paquetes `packs/`
externos al APK: `manifest.json`, `rules.json`, `lexicon.txt`, `ngrams.txt`. La
app lo carga a traves de JNI (`libblood_jni.so` + `libteclado_blood.so`) y expone
`suggest_ex` (correcciones, splits y prefijos en chips, maximo 3 con prioridad
correccion > split > prefijo; autocorreccion automatica solo al pulsar espacio si
el top de correccion trae `auto=1`) y prediccion de siguiente palabra. Los
packs se descargan fuera de la app (navegador/`gh`/`curl`), se validan por tamano y
SHA-256 contra el catalogo y se instalan atomicamente mediante el selector SAF;
el APK base no contiene diccionarios.

### Tema Blood y atribucion

El tema Blood (fondo oscuro, acentos rojos `#DC1F3A`, tipografia mono y
condensada) se inspira en los tokens visuales de [blood-lang.org](https://blood-lang.org),
proyecto de Anomaly bajo licencia MIT; BloodBoard no es oficial ni tiene
afiliacion. Las fuentes incluidas (OpenMono Kinky, OpenMono Cond y Anton) son OFL
1.1 y sus textos completos viajan en el APK. Existe tambien un tema Clasico y tres
formas de tecla compartidas (Gota, Cuadrado, Redondo).

### Como se construyo

El proyecto se desarrollo con OpenCode (agente de programacion con IA) siguiendo
un plan por hitos con verificacion independiente: cambios pequenos, tests JVM por
logica, gates de build (tests debug/release, R8, `aapt2`, `apksigner`,
`zipalign`), emulador Android API 36 para los flujos tactiles y limpieza de
temporales. El motor Blood se construyo con su toolchain y se valido con pruebas
propias de carga de packs, evaluacion y latencia host.

### Mediciones reales (2026-12-25)

- APK release 0.1.12: **985653 bytes** (objetivo <= 2 MB, sin diccionarios dentro),
  42 entradas en el zip, firmada v2/v3, `zipalign -c -P 16 4` correcto, 0 permisos.
- `libteclado_blood.so` arm64: **421952 bytes**
  (`125c11b8b203a922e221351bcc28d62fc173434228a4c11771cb8b40ec25bd6f`).
- Packs: ES 0.2.2 **253027 bytes**, EN 0.1.0 **273436 bytes**, RU 0.1.0 **307024
  bytes**; lexicos de 25511, 26209 y 26154 palabras; 30078, 30052 y 30046 n-gramas.
- Tests JVM: **17 suites, 250 tests por variante** (Debug y Release, 0 fallos).
- Evaluacion del motor: **212/212** casos (ES 109/109, EN 55/55, RU 48/48).
- Latencia host x86_64 (Blood 0.0.21, 20000 peticiones, calentamiento 2000): peor
  p95 **~1.406 ms** en RU (`suggest want=1 приветт m2`, 1405.80 us); `suggest_ex`
  peor p95 **0.774 ms** (`holamundo`, 773.89 us); no medida en dispositivo arm64.
- APK debug (desarrollo/emulador): 4004508 bytes (incluye `arm64-v8a` y stub
  x86_64).
- Limites: CJK y RTL fuera de alcance; sin medicion de latencia en movil arm64; el
  emulador x86_64 no ejecuta prediccion real (stub); el motor core necesita la
  toolchain Blood (no publica) para recompilarse, y regenerar los packs requiere los
  exports de Tatoeba (CC BY 2.0 FR).
