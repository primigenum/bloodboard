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
| Version | `0.2.2-blood` (versionCode `39`) |
| ABI de la release | `arm64-v8a` |
| Android | minSdk 28 (Android 9), targetSdk 35, compileSdk 35 |
| Permisos | ninguno (sin `INTERNET`) |
| APK release | `bloodboard-0.2.2-blood.apk`, 1378249 bytes |
| SHA-256 del APK | `dc5a04c6ec3ef9a1560716425ac647beced311c4c7609b06dd5adf832b7f6694` |
| APK debug | `bloodboard-0.2.2-blood-debug.apk`, 4972104 bytes, SHA-256 `ce943a1cb723748858dbf2c056a740bfe2fafa2b421faadd99d625bb3b5a2016` |
| `mapping.txt` release | 3710717 bytes, SHA-256 `5c4e1d3ab3190eb84b66f700815ff7d62a4f7dc33fb8cf26a51b160d17c03c28` |
| Packs del catalogo | ES `0.2.4` (`es-0.2.4.zip`, 723851 bytes), EN `0.2.0` (`en-0.2.0.zip`, 778814 bytes), RU `0.2.0` (`ru-0.2.0.zip`, 716451 bytes) |
| Licencia | MIT-0 (ver `LICENSE` y `NOTICE`) |

## Descargas

La distribucion son releases de GitHub en `primigenum/bloodboard`. Hacen falta
varias porque las URLs de los packs llevan la version del pack y estan fijadas
dentro del catalogo embebido en el APK:

- `v0.1.0`: APK release `0.1.33-blood`, packs EN/RU 0.1.0, `catalog.json` y `SHA256SUMS`; `0.1.32-blood` queda como historico.
- `v0.2.1`: historico, pack ES 0.2.1, `catalog.json` y `SHA256SUMS`.
- `v0.2.2`: historico, pack ES 0.2.2, `catalog.json` y `SHA256SUMS`.
- `v0.2.3`: pack ES 0.2.3, `catalog.json` y `SHA256SUMS`.
- `v0.2.4`: publicado, pack ES 0.2.4, `catalog.json` y `SHA256SUMS`.
- `v0.2.0`: publicado, APK release `0.2.0-blood`, packs EN/RU 0.2.0, `catalog.json` y `SHA256SUMS`.

El catalogo embebido en la APK `0.2.0-blood` apunta a `v0.2.4` (ES) y `v0.2.0`
(EN/RU), ya publicados con los assets de las tablas de abajo. La APK
`0.2.0-blood` es el asset `bloodboard-0.2.0-blood.apk` del release `v0.2.0`
(1327561 bytes, SHA-256 `3a2d278d…`); la copia local de desarrollo es
`bloodboard-0.2.0-blood.apk` en la raiz del proyecto.

Paginas de release:

- `https://github.com/primigenum/bloodboard/releases/tag/v0.1.0`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.1`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.2`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.3`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.4`
- `https://github.com/primigenum/bloodboard/releases/tag/v0.2.0`

### Assets de `v0.1.0`

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `bloodboard-0.1.33-blood.apk` | 1270289 | `1ddeafc8c29b974ff8998efce335e83e0167775fd808b7295fe9726b52751cde` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/bloodboard-0.1.33-blood.apk` |
| `en-0.1.0.zip` | 273436 | `725286ad8c5e495677e8bd31fc8c79a66e3b5ed9f8b6178726c7f4f1de9fe1bb` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/en-0.1.0.zip` |
| `ru-0.1.0.zip` | 307024 | `ba2edc857c2357dc29684c4929e5390a5e0c701a25c58f587ec1526702007746` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/ru-0.1.0.zip` |
| `catalog.json` | 1848 | `240d2af26446bea2c6a4c8608388c931d8e31571d9855a42a3c8f8f2c97c1d28` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/catalog.json` |
| `SHA256SUMS` | 331 | `adbcefd47906710fa82547d300be1ee66383936b8ab99b79ca27d20e25fa6767` | `https://github.com/primigenum/bloodboard/releases/download/v0.1.0/SHA256SUMS` |

La APK anterior `bloodboard-0.1.32-blood.apk` (1264337 bytes, SHA-256
`05a3aacb4273b4e49ff7dde131527ad18de53b42651c64a468f44791ee86ef2c`) queda como
historico y ya no es el asset activo de `v0.1.0`.

### Assets de `v0.2.2` (historico)

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `es-0.2.2.zip` | 253027 | `54d4d16c769fd51f9895afe5a84631fa275f7042002494622bf887f271b820ee` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.2/es-0.2.2.zip` |
| `SHA256SUMS` | - | no publicado (historico) | `https://github.com/primigenum/bloodboard/releases/download/v0.2.2/SHA256SUMS` |

### Assets de `v0.2.3`

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `es-0.2.3.zip` | 727687 | `cd5b68bc183f13e5ec8e71d0996a380953de4f8883dbaf94707397902652504b` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.3/es-0.2.3.zip` |
| `catalog.json` | 1848 | `240d2af26446bea2c6a4c8608388c931d8e31571d9855a42a3c8f8f2c97c1d28` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.3/catalog.json` |
| `SHA256SUMS` | 158 | `7979caf419ca93d61c5cb6a90bad0f38c8b852117ccf94ee36f9a4d4a9fc9f22` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.3/SHA256SUMS` |

### Assets de `v0.2.4`

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `es-0.2.4.zip` | 723851 | `b51ddfe6ca8cf14ff85dbbd8071a05cf11f23a21847a805d3ac2c955c01dcebe` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.4/es-0.2.4.zip` |
| `catalog.json` | 1848 | `65733384a660c229ef0ed0649d739c1b2ac120a19ee939b4bb3dac3057ff91bc` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.4/catalog.json` |
| `SHA256SUMS` | 158 | `d2f3103ff4bb0a716726ba3dd4895093f00019cdc2749926f3f2431a58175551` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.4/SHA256SUMS` |

### Assets de `v0.2.0`

| Fichero | Bytes | SHA-256 | URL |
|---|---|---|---|
| `bloodboard-0.2.0-blood.apk` | 1327561 | `3a2d278d6cff53f5feeabf1d0f12a64cafc3c43626c4d16722183e680dbf554d` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.0/bloodboard-0.2.0-blood.apk` |
| `en-0.2.0.zip` | 778814 | `afe1bb9ebd3268a64506db7035bc20da7c2741c39dc197d16b1b159b8a7bfb39` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.0/en-0.2.0.zip` |
| `ru-0.2.0.zip` | 716451 | `3e3a1c56bce5c6ee4f05a040a0530e2d142f1b3b6a4d357daa88eb2201e1cdb1` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.0/ru-0.2.0.zip` |
| `catalog.json` | 1848 | `65733384a660c229ef0ed0649d739c1b2ac120a19ee939b4bb3dac3057ff91bc` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.0/catalog.json` |
| `SHA256SUMS` | 330 | `bbc050ee06647790e2ac148f6fb49bc57039fe76b827c150f0efa7ffb80aba27` | `https://github.com/primigenum/bloodboard/releases/download/v0.2.0/SHA256SUMS` |

`catalog.json` es el mismo fichero en el repo del core y el embebido en el APK
(1848 bytes, SHA-256
`65733384a660c229ef0ed0649d739c1b2ac120a19ee939b4bb3dac3057ff91bc`): lista los tres
packs con id, version, layout, tamano, SHA-256, licencia y URL de descarga. El
catalogo vigente en `0.2.0-blood` apunta a ES `0.2.4` (`es-0.2.4.zip`, 723851
bytes, `b51ddfe6…`), EN `0.2.0` (`en-0.2.0.zip`, 778814 bytes, `afe1bb9e…`) y RU
`0.2.0` (`ru-0.2.0.zip`, 716451 bytes, `3e3a1c56…`), ya publicados en los releases
`v0.2.4` y `v0.2.0` (las URLs del catalogo apuntan a assets existentes). La app no
descarga nada: los zips se bajan con el navegador o
con `gh`/`curl` y se importan desde Ajustes. Las filas de `v0.2.1`/`v0.2.2` son
historicas, no se publicaron y se conservan como referencia. Copias locales para
desarrollo en `teclado_blood_core/build/packs/es-0.2.4.zip`,
`en-0.2.0.zip` y `ru-0.2.0.zip`; `teclado_blood_app/app/build/outputs/apk/release/bloodboard-0.2.2-blood.apk`
y `teclado_blood_app/app/build/outputs/apk/debug/bloodboard-0.2.2-blood-debug.apk`.

### Verificar integridad

Con GitHub CLI (`gh` autenticado o no, los repos son publicos):

```sh
mkdir -p bloodboard-v0.1.0 bloodboard-v0.2.3
gh release download v0.1.0 -R primigenum/bloodboard -D bloodboard-v0.1.0
gh release download v0.2.3 -R primigenum/bloodboard -D bloodboard-v0.2.3
cd bloodboard-v0.1.0
sha256sum -c SHA256SUMS
cd ../bloodboard-v0.2.3
sha256sum -c SHA256SUMS
```

Salida esperada: todas las lineas indican coincidencia (en locale ingles
`OK`; en espanol `La suma coincide`):

```text
bloodboard-0.1.33-blood.apk: OK
catalog.json: OK
en-0.1.0.zip: OK
ru-0.1.0.zip: OK
catalog.json: OK
es-0.2.3.zip: OK
```

Alternativa con `curl` para un fichero concreto:

```sh
curl -fL -O https://github.com/primigenum/bloodboard/releases/download/v0.1.0/bloodboard-0.1.33-blood.apk
sha256sum bloodboard-0.1.33-blood.apk
```

El SHA-256 debe ser exactamente el de la tabla. Si no coincide, borra el fichero y
vuelve a descargarlo desde la URL del release; no lo instales.

## Instalacion con ADB

Requisito: Android 9 o superior en un dispositivo `arm64-v8a` y `adb` con el
dispositivo autorizado (`adb devices` debe mostrar `<serial> device`).

```sh
adb install -r bloodboard-0.2.0-blood.apk
# Success
adb shell ime enable primigenum.blood.keyboard/.TecladoBloodService
adb shell ime set primigenum.blood.keyboard/.TecladoBloodService
adb shell settings get secure default_input_method
# primigenum.blood.keyboard/.TecladoBloodService
```

Para llevar el pack ES al dispositivo (opcional; solo si se va a importar por el
selector de archivos del sistema):

```sh
adb push es-0.2.4.zip /sdcard/Download/es-0.2.4.zip
```

Despues abre Ajustes de BloodBoard en el teclado y elige **Importar pack** (ver
siguiente seccion). Si `adb install -r` falla con un error de firma
(`INSTALL_FAILED_UPDATE_INCOMPATIBLE`), hay otra compilacion instalada con otra
clave (por ejemplo un APK debug): desinstala la anterior con
`adb uninstall primigenum.blood.keyboard` (borra ajustes y packs instalados) o instala
en un dispositivo limpio.

## Instalacion manual (personas)

Estado publicado hoy: la APK publicada es `0.2.0-blood` (`v0.2.0`) con packs EN/RU
0.2.0; el pack ES 0.2.4 esta en el release `v0.2.4`. Los releases `v0.2.4` y
`v0.2.0` ya contienen todos los assets del catalogo embebido.

Los pasos 5 y 6 describen la interfaz de `0.2.2-blood` (DICCIONARIOS con packs
habilitados, **Importar diccionario**, **Usar ahora** y espacio largo que abre el
selector de diccionarios habilitados, con **Cambiar de teclado** si hay otro teclado
habilitado); en la APK publicada `0.2.0-blood` la seccion DICCIONARIOS usa el boton
**Activo** por pack y el espacio largo abre el selector de teclado del sistema.

1. Descarga `bloodboard-0.2.0-blood.apk` desde
   `https://github.com/primigenum/bloodboard/releases/tag/v0.2.0` en el navegador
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
   (`es-0.2.4.zip` desde `v0.2.4` para espanol; `en-0.2.0.zip` o
   `ru-0.2.0.zip` desde `v0.2.0` para ingles o ruso), abre Ajustes de BloodBoard
   -> **DICCIONARIOS** -> **Importar diccionario** y elige el zip descargado en
   el selector de archivos del sistema. La app comprueba tamano y SHA-256 contra
   el catalogo; si no coinciden rechaza el archivo y conserva el pack anterior.
   Al terminar aparece `Pack es 0.2.4 instalado` (o el idioma correspondiente);
   el pack importado queda habilitado y, si no habia otro activo, pasa a ser el
   activo (si ya habia uno, pulsa **Usar ahora** en la fila para activarlo).
6. Cambia de idioma con la tecla `ES`/`EN`/`RU` (si esta visible; al mantenerla
   pulsada con otro teclado habilitado abre el selector de teclado del sistema), con
   la pulsacion larga del espacio (abre el selector de los diccionarios habilitados;
   con uno solo abre el selector de teclado del sistema si hay otro teclado y si no
   no hace nada) o desde Ajustes; el espacio sigue mostrando el idioma activo. El
   pack ES es el recomendado para empezar.
7. Opcional: instala [Obtainium](https://github.com/ImranR98/Obtainium) en el movil
   y anade `https://github.com/primigenum/bloodboard` para seguir las releases y
   actualizar comodamente. Obtainium es una app aparte y usa red para consultar
   GitHub; BloodBoard nunca usa red. El ultimo release con APK es `v0.2.0`.

## Uso y ajustes

- **Aplicar corrección automática** y **Sugerencias**: se activan o desactivan en
  Ajustes. Por defecto **Sugerencias** está activo y **Aplicar corrección
  automática** desactivado: al escribir `bken` aparecen arriba los chips `bien` y
  `buen` sin cambiar el texto; espacio, signo y Enter dejan `bken` tal cual, y tocar
  un chip reemplaza solo esa palabra. Si se activa la corrección automática,
  espacio y signo aplican la corrección; Enter nunca autocorrige. Un signo de cierre
  pegado a una palabra manual desconocida con corrección en caché aplica esa
  corrección al activar el ajuste (`perrro,` -> `perro,` en texto plano) y sin él
  deja la palabra cruda con su marca (`perrro,`); una palabra conocida queda plana
  (`hola,`). Tras tocar un chip, el primer signo de cierre se pega a la palabra del
  chip con independencia del ajuste (`palabra.`), pero una letra conserva el espacio
  del chip y abre una palabra nueva (`palabra x`).
- **Sugerencias contextuales**: el motor usa las dos palabras anteriores
  (`prev1`/`prev2`, `suggest_ex_ctx`): tras `hola` + `q` el chip superior es
  `qué`, tras `hola que` + `t` es `tal`, y la prediccion de siguiente palabra
  propone `qué` tras `hola` y `tal` tras `hola que`. La franja tiene 3 huecos
  fijos e iguales (izquierda, centro, derecha): muestra como maximo 3 chips con
  prioridad correccion > split > prefijo y es estatica (no revisa ni cambia texto
  en segundo plano).
- **Correccion contextual de palabras cortas**: para palabras desconocidas de
  2–3 caracteres el motor propone una `C` (chip) si hay una palabra del lexico a
  1 edicion que continue el bigrama (`prev1`) o el trigrama (`prev2`/`prev1`),
  con margen de 1.5 sobre la segunda candidata; siempre `auto=false` (el chip
  nunca se aplica solo con espacio o signo). Ejemplos: `Hola que tsl` -> chip
  `tal` (`Tsl` -> `Tal`), `no entiendo por qe` -> `que`, `eso es mu raro` ->
  `muy`, `me boy a casa` -> `voy`. Excepcion real: `boy` tras `yo` devuelve
  `soy` y `voy` (`yo soy` pesa 414 en el corpus frente a `yo voy` 62). Sin
  contexto (`tsl` suelto o `tsl zzz`) no hay `C`, y las palabras conocidas no
  reciben `C`. La app pide correcciones desde 2 caracteres
  (`MIN_CORRECTION_SCALARS = 2`), pero la autocorreccion automatica en frontera
  sigue exigiendo al menos 4 (`MIN_AUTOCORRECT_LENGTH = 4`): una palabra corta
  muestra chip y nunca se autocorrige al pulsar espacio o signo.
- **Correcciones de 2 ediciones y continuacion de palabra marcada**: el motor
  admite 2 ediciones desde 4 escalares (1 edicion por debajo de 4, medido en code
  points; `BloodEngine.maxEditsForWord`). Las correcciones `C` de 2 ediciones para
  4+ escalares (4 o mas, sin tope superior: el core limita a
  `min(max_edits, max_edits_cap, 2)`) llegan con `auto=false`, asi que solo se ofrecen como chip y
  cambian el texto al tocar; la autocorreccion automatica sigue limitada a `auto`
  (distancia <=1) y nunca aplica una correccion a distancia mayor. Si una letra
  continua la palabra marcada como desconocida, la marca y su menu se conservan
  (no accionables) hasta el resultado del motor para la nueva composicion:
  conocida -> texto plano, desconocida -> nueva marca. El subrayado rojo de la
  composicion viva cubre la palabra marcada y su continuacion; al confirmar en
  frontera o con Enter con la peticion de la nueva composicion aun en vuelo se
  envian los spans de la palabra confirmada completa y se recuerda en la memoria
  FIFO de 64 palabras, con el mismo gating (nunca en contraseña, campos
  restringidos, `noSuggestions`, `noPersonalizedLearning` o sugerencias
  desactivadas).
- **Extensiones puras sombreadas por un prefijo más largo**: una corrección `C`
  que solo alarga la palabra tecleada (sin edición interna;
  `SuggestionPolicy.isPurePrefixExtension`) se descarta si existe al menos un
  prefijo `P` estrictamente más largo que esa corrección (`isShadowedExtension`):
  no se ofrece como chip `C` ni en la franja ni en el menú modal y no se
  autocorrige en frontera (`effectiveCorrection`). Con un `P` más largo, los
  prefijos largos ocupan los huecos; sin él se mantiene el comportamiento
  (`transcripcione` -> `transcripciones`). Las correcciones con edición interna
  (`perrro` -> `perro`) siguen mostrándose y autocorrigiéndose.
- **Cursor, seleccion y edicion segura**: una seleccion de texto limpia los chips
  y la composicion; tocar un chip obsoleto no cambia el texto. Mover el cursor a
  mitad de palabra limpia los chips y no sustituye nada; al volver al final se
  recalculan. Un chip `Replace` valida la palabra anterior real, no reemplaza si
  hay seleccion ni a mitad de palabra, evita doblar el espacio cuando ya hay un
  espacio o signo detras y no sustituye palabras de mas de 32 caracteres. Las
  peticiones se deduplican por posicion (ocurrencias identicas) y los resultados
  tardios tras cambiar la seleccion se descartan.
- **Chip de prefijo y composicion**: si escribes `deber`, borras una letra y la
  vuelves a teclear, la palabra sigue siendo contexto de las sugerencias: al
  teclear al final de una palabra confirmada la app readopta la palabra completa
  (no solo la letra nueva) para que el motor proponga `deberías` como prefijo; si
  el campo acepta la region pero ignora la readopcion y duplica la letra nueva, la
  retira y vuelve al modo de solo la letra. Al tocar un chip `PREFIX` sin
  composicion activa la app reemplaza la palabra anterior por el chip (por ejemplo
  `deber` + `deberías` deja `deberías `) en vez de insertarlo detras; solo
  reemplaza si el chip extiende la palabra (sin distinguir mayusculas), la palabra
  tiene 32 escalares o menos y el texto previo coincide, y no hace nada si hay
  seleccion o el cursor esta a mitad de palabra. La franja nunca muestra un chip
  `PREFIX` igual a la palabra tecleada; con composicion activa un `PREFIX` igual a
  la palabra se ignora sin borrar ni escribir, mientras que las demas predicciones
  `PREFIX` (incluidas tildes o erratas que no extienden la palabra) siguen
  insertando como en `0.1.29`. Antes de aplicar el chip se
  comprueba que el texto real antes del cursor (`textBeforeCursor(composition.length)`)
  coincide con la composicion local: si coincide, aunque el host haya perdido la
  region de composicion, el chip sigue por la rama de insercion, de modo que no
  duplica la palabra; solo si el texto real ya no coincide se limpia la
  composicion local y el chip se decide como sobre palabra confirmada. La
  escritura del chip es verificada (pensada para campos como WhatsApp que ignoran
  o ensanchan la region de composicion): primero cierra la composicion del host
  (`finishComposingText`; si falla o no se puede leer el texto, no escribe y
  bloquea escrituras hasta un callback autoritativo o hasta que una escritura
  posterior acote la región con `setComposingRegion` aceptado), borra solo si el
  texto real termina en la palabra/composicion, comprueba cuanto borro el host y
  restaura lo perdido si borro de menos o de mas; al escribir comprueba que el
  texto antes del cursor es el prefijo esperado mas el chip y, si el host conservo
  una region mas ancha y sustituyo texto previo, retira lo insertado y restaura la
  ventana capturada antes de abortar. Ejemplo en WhatsApp: al escribir `Por cuerto`,
  tocar el chip `cierto` deja `Por cierto ` sin duplicar texto ni dejar restos de
  la composición. Si el campo rechaza la escritura
  final, se restaura la palabra anterior o la composicion borrada para no perder
  texto; al borrar con
  composicion un rechazo de `setComposingText` no avanza el estado local. Los
  callbacks atrasados u offsets obsoletos del host no descartan una composicion
  valida: se conserva mientras `textBeforeCursor` siga coincidiendo con la
  composicion y la seleccion real este colapsada al final o dentro de ella. Si el
  campo se reinicia con `restarting` y la misma conexion, la composicion no se
  descarta.
- **Splits y errata unica**: ademas de los splits exactos (`holamundo` ->
  `hola mundo`), si la pasada exacta no da split el motor tolera 1 errata en la
  palabra: 2 piezas con 1 edicion total (letra que falta, sobra, cambia o se
  transpone) en una pieza y la otra exacta, palabra de 5 a 16 caracteres, pieza
  aproximada de 3 o mas. Ejemplos: `Holanque`/`holanque`/`HOLANQUE` ->
  `Hola que`/`hola que`/`HOLA QUE`, `holque`, `holsque`, `holaquw` y `holaqeu`
  -> `hola que`. Palabras conocidas, `Mixed`, digitos, simbolos, `holaqu` y
  `holaq` no dan split. El split nunca autocorrige (`auto=false`): solo cambia el
  texto al tocar su chip.
- **Franja de 3 huecos**: la sugerencia mas probable (`chips[0]`) va al centro,
  aunque sea `+ Añadir` o una prediccion de siguiente palabra si es el unico chip o
  el primero. Para el resto, en orden: los chips de palabra nueva (siguiente
  palabra y `+ Añadir`) prefieren la derecha y los demas (correcciones, splits y
  prefijos) la izquierda; si el hueco preferido esta ocupado usan el otro y los
  desbordes se descartan. Tocar un hueco vacio no hace nada; solo responden los
  chips visibles, sin cambiar texto en segundo plano.
- **Chip `+ Añadir` / diccionario de usuario**: con **Sugerencias** activo, motor
  listo (`READY`) y pack activo, al escribir una palabra valida de al menos 2
  caracteres que el motor no conoce, la franja añade al final `+ Añadir «palabra»`
  solo si queda hueco: los chips del motor (correccion > split > prefijo, hasta 3)
  nunca se desplazan; con 3 chips del motor no cabe `+ Añadir`; con 0-2 entra en el
  hueco libre (centro si es el unico chip; derecha junto a 1-2 chips del motor, por
  ejemplo `Hola que` al centro y `+ Añadir «Holanque»` a la derecha). Un prefijo
  `P` ya no suprime `+ Añadir` y no se duplica el texto tecleado. Tocarlo solo
  añade la palabra al diccionario de usuario del pack activo,
  sin cambiar el texto ni el cursor: a partir de ahi el motor la trata como conocida
  (sin autocorreccion ni chips de correccion), la ofrece como prefijo y tambien en
  `next_words` y en el contexto (`suggest_ex_ctx`), con peso creciente por orden de
  insercion en el motor. El resultado del alta se avisa con un Toast (`add_word_*`:
  anadida, ya presente, rechazada...); si no prospera, el lexico se revierte. Las
  palabras de usuario tambien se ofrecen como candidatos `C`/`S` con origen `u`. Si
  **Sugerencias** esta desactivado, el sistema pide
  `noSuggestions`/`noPersonalizedLearning` o no hay motor `READY`, el chip no
  aparece; sin pack activo no hay chips y se muestra el aviso `NO_DICTIONARY`,
  mientras que con pack activo y motor no listo la franja queda vacia sin aviso.
- **Subrayado rojo y menú de palabra desconocida**: cuando escribes una palabra
  que el motor no conoce y las sugerencias y la personalización están permitidas
  (2 a 32 letras, motor listo y pack activo, fuera de campos de contraseña o
  restringidos), el hueco izquierdo de la franja muestra la palabra con subrayado
  rojo ondulado en lugar de `+ Añadir`, y centro/derecha muestran hasta dos chips
  rápidos del motor y, si queda hueco (0-1 chips del motor), el chip
  `+ Añadir «palabra»`. Tocar ese chip abre sobre el teclado un menú con el
  título subrayado, todas las correcciones, splits y prefijos del motor sin
  duplicados, la fila «Añadir «palabra» al diccionario» (con el mismo gating que
  `+ Añadir`, aunque no quede hueco en la franja) y «Desistir»; se cierra al tocar
  fuera, al pulsar Desistir, al aplicar una opción o al cambiar la palabra o el
  campo. Aplicar un candidato hace el mismo cambio de texto que el chip equivalente
  y se rechaza si la palabra cambió, hay selección o el cursor está a mitad de
  palabra; añadir reutiliza el mismo flujo del diccionario de usuario. No cambian
  la altura del teclado ni la geometría de las teclas. Limitación Android: el
  subrayado rojo ondulado garantizado solo se dibuja en la franja del teclado.
  Mientras la palabra en composición es desconocida
  y permitida, la app intenta además un subrayado rojo en el texto de la otra app:
  en lugar del texto plano de la composición envía un texto con `UnderlineSpan`
  estándar y `ForegroundColorSpan` con el color de peligro del tema activo
  (`#FF4057` en Blood), con el mismo gating (nunca en contraseña, campos
  restringidos, `noSuggestions`, `noPersonalizedLearning` o sugerencias
  desactivadas) y solo si la región del host coincide con la composición en curso
  (cursor al final y texto antes del cursor igual), para no reescribir una región
  más ancha o desplazada; al desaparecer la marca con composición viva se vuelve
  al texto plano, y si crear los spans falla se usa texto plano. Desde un IME no
  hay API para pintar ondulado rojo en el texto de otra app: el host puede ignorar
  los spans y el rojo del subrayado en el host es best-effort; el ondulado
  garantizado es el de la franja. Las continuaciones que el motor da por conocidas
  (`hola` + `s` -> `holas`) no se marcan ni ofrecen `+ Añadir`; las desconocidas
  (`holam`) muestran subrayado y `+ Añadir`, y al confirmarlas con espacio o signo
  pegado (`holam,`/`holam.`) conservan la marca en la palabra; un resultado
  incompleto (`complete=false`) solo ofrece `+ Añadir` sin subrayado ni marca. Al
  confirmar una palabra desconocida accionable
  (espacio, signo o Enter) la app envía los mismos spans sobre la palabra
  confirmada y la recuerda en una memoria de sesión de hasta 64 palabras (FIFO,
  sin persistencia): si el host conserva spans en `commitText`, el rojo
  permanece tras confirmar; tocar la palabra (solo llega por `onUpdateSelection`
  con una selección nueva) mueve el cursor al final y reabre el menú de la palabra
  confirmada, donde añadir la reescribe en plano y `Desistir` conserva texto y
  rojo. La memoria se limpia al cambiar de campo, desactivar sugerencias, cambiar
  ajustes o cubrir la palabra con una selección. Limitación: el host debe
  conservar los spans en `commitText` y notificar el toque como selección nueva;
  los spans Android reales y el cableado del servicio no se cubren en los tests
  JVM. Las trazas `bloodboard-traces-v2`: aplicar una
  fila del menú emite `CHIP`/`ADD_WORD` sin `slot` y el hueco de palabra
  desconocida cuenta como `null`.
- **Aprendizaje local**: con **Sugerencias** y el interruptor **Aprender de cómo
  escribes** activos (activado por defecto), la app aprende de la escritura
  (pares y trigramas de palabras confirmadas, delta 1) y refuerza las predicciones
  que tocas (delta 4) usando las dos palabras anteriores; mejora la siguiente
  palabra y el ranking contextual. Solo aprende palabras formadas por letras Unicode de 1 a 32 escalares
  (`LearningStore.isLearnableWord`), no aprende en seleccion, borrados, cursor,
  con sugerencias apagadas ni en campos de contraseña (`password`,
  `visible_password`, `web_password`, `number_password`) o con
  `IME_FLAG_NO_PERSONALIZED_LEARNING`, donde tampoco se personaliza el motor; otros
  campos restringidos (email/URI por `noSuggestions`) bloquean aprendizaje y
  sugerencias, no la personalizacion. Si tocas un chip y lo primero que haces es borrar
  exactamente ese texto insertado, se revierte ese refuerzo (resta 4, suelo 0) y
  se reaplica la personalizacion. El peso decae con semi-vida fija de 30 dias UTC:
  `effectiveCount` divide el contador entre 2 por cada bloque completo de 30 dias
  (division entera; bloques parciales y dias futuros no decaen) y se aplica al
  leer, registrar, rankear y reenviar al motor (`entriesForReplay` usa el peso
  efectivo); `record` decae la fila existente al dia actual antes de sumar y
  `merge` de duplicados decae ambos al dia mas reciente. Los datos
  se guardan en el almacen privado de la app
  con un debounce de 750 ms y se vuelcan al cambiar de campo o de pack. El formato
  es `learning.tsv` v2 (`blood-learning-v2`, columnas
  `prev2/prev1/next/count/lastSeenEpochDay`, maximo 4000 filas, contador
  <= 1 000 000, cota de fichero 1 656 018 bytes); las filas caducan tras 90 dias
  sin uso y las que decaen a 0 se descartan al cargar y del resumen; se poda por
  utilidad (peso efectivo, ultimo uso y clave) y se guarda por clave, sin reescribir
  el fichero si el contenido no cambia; un `learning.tsv` v1 se lee fechandolo con el dia actual y se
  reescribe en v2. Las palabras borradas se guardan en `learning_blocklist.txt`
  (`blood-learning-blocklist-v1`, minusculas, maximo 2000 FIFO) y dejan de
  aprenderse; la lista negra no se exporta.
- **Promoción automática al diccionario**: una palabra nueva que el motor del pack
  no conoce (y que no esté en tu diccionario ni en la lista negra) se añade sola a
  Mi diccionario tras **3 usos confirmados** (espacio/signo o Enter sobre la palabra;
  nunca cuentan tocar chips, `+ Añadir`, borrar ni seleccionar). Solo cuentan
  palabras de letras Unicode de 2 a 32 escalares con el interruptor **Aprender de
  cómo escribes** activo; en campos de contraseña o restringidos no se cuenta, y
  desactivar el interruptor pausa las confirmaciones sin borrar datos. La
  confirmación no bloquea el tecleo: al pulsar frontera o Enter se encola la
  palabra y un hilo de fondo único (`promotion-worker`, FIFO) consulta el pack y
  guarda la promoción; el hilo de la interfaz nunca espera al motor ni al disco,
  las confirmaciones encoladas no se pierden al cerrar el servicio y un fallo solo
  queda en el diagnóstico. Se guarda en
  `learning_promotions.tsv` (`blood-promotion-v1`, filas
  `word/count/lastSeenEpochDay/state`: `c` candidata, `a` auto-promocionada, `r`
  rechazada al borrarla a mano), con máximo 4000 filas, contador <= 1 000 000,
  caducidad de candidatas tras 90 días sin uso y cota de 636 019 bytes. Si el
  diccionario está lleno (2000 palabras) solo se desaloja una palabra
  auto-promocionada (nunca manual) por menor uso, último uso más antiguo y palabra;
  si no hay ninguna desalojable la candidata queda en 3 sin añadirse. Añadir una
  palabra a mano la deja manual y nunca se desaloja. Exportar/importar no mueven
  estas marcas: al importar diccionario las palabras importadas quedan manuales.
- **Mi diccionario y Palabras aprendidas**: en Ajustes, la seccion APRENDIZAJE Y
  PALABRAS muestra el contenido del pack activo en pantallas hijas: la fila **Mi
  diccionario** (recuento de palabras propias) abre la lista de palabras con
  `Borrar` por palabra, `Borrar todo` con confirmacion, **Exportar** e **Importar**;
  la fila **Aprendizaje local** (recuento de palabras aprendidas) contiene el
  interruptor **Aprender de cómo escribes** (persistente, activado por defecto;
  apagado no aprende ni personaliza el motor y no borra datos, al reactivarlo se
  reaplica y se reenvía el aprendizaje) y la fila **Palabras aprendidas** abre el
  resumen (`N palabras · M contextos · 4000 máximo · se limpian solas tras 90 días
  sin uso`), **Exportar**, **Importar** y la lista con `Borrar` por palabra y
  `Borrar todo` (siempre visible; ya no existe el interruptor «Mostrar palabras
  aprendidas»). Con un pack activo **Exportar** e **Importar** estan siempre
  visibles y `Borrar todo` mientras hay filas (sin pack activo se muestra el aviso
  de que no hay diccionario activo y se ocultan acciones y lista). `Borrar` sobre una palabra
  aprendida la anade a la lista negra y elimina sus filas y su candidata a
  promocion (no vuelve a aprenderse ni a promocionarse); `Borrar todo` limpia
  filas, lista negra y candidatas, pero conserva el diccionario y las palabras
  auto-promocionadas o rechazadas. Borrar una palabra del diccionario marca esa
  palabra como rechazada (no se volvera a promocionar sola) y borrar todo el
  diccionario vacia tambien las promociones; en ambos casos el aprendizaje queda
  intacto. Limites: diccionario de usuario 2000 palabras (maximo 32 escalares
  Unicode y 128 bytes UTF-8); aprendizaje 4000 filas con contador <= 1 000 000;
  promociones 4000 filas / 636 019 bytes con candidatas que caducan tras 90 dias.
  **Exportar/Importar** usan el selector SAF del sistema
  (sin permisos de almacenamiento): exportar pide aceptar el aviso de que el
  fichero es texto plano sin cifrar (la ubicacion elegida puede ser una nube) y
  escribe directo al URI elegido, sin recuentos previos; importar muestra una
  confirmacion con recuentos (añadidas / ya existentes / no validas / total, o
  filas nuevas / actualizadas / total), escribe en local solo al confirmar y no
  cambia nada si se cancela. Diccionario: `blood-lexicon-v1`, merge
  case-insensitive conservando la grafia existente, rechaza un resultado de mas de
  2000 palabras sin recortar; aprendizaje: `.tsv` v2 (acepta v1 y lo convierte a
  v2), al fusionar filas duplicadas decae la mas vieja al dia mas nuevo antes de
  sumar con tope 1 000 000, conserva el ultimo uso mas reciente,
  poda a 4000 filas y aplica filtro de letras, caducidad, peso efectivo y lista negra; rechaza
  ficheros de mas de 4 MiB o mas de 20 000 lineas o con UTF-8 no estricto. La
  escritura local de la importacion es atomica y solo ocurre tras confirmar; la
  exportacion escribe directo al URI elegido. El diccionario exportado no lleva
  metadatos y la exportacion no incluye promociones ni candidatas; al importar
  diccionario las palabras nuevas son manuales y se reconcilian las marcas de
  promocion locales.
- **DIAGNÓSTICO**: la fila **Diagnóstico y trazas** de la sección **SISTEMA** abre
  la pantalla hija **DIAGNÓSTICO**, que reúne el registro técnico local y las
  trazas de escritura:
  explica que nada se envía y que se pueden exportar o borrar, y muestra el resumen
  (`Diagnóstico: N eventos / B` y `Trazas: activadas|desactivadas · N eventos / B`).
  En la pantalla hija **DIAGNÓSTICO**, el botón etiquetado **Compartir diagnóstico
  y trazas** pide confirmación de texto plano que avisa si se envían trazas
  (cancelar no escribe ni abre selector); prepara fuera del hilo principal los
  textos en `cacheDir/share/`
  (`bloodboard-diagnostico.txt` y, solo si hay trazas con eventos >0,
  `bloodboard-trazas.jsonl`), limpia solo esos dos ficheros y abre el selector del
  sistema (`ACTION_SEND_MULTIPLE` con ambos, o `ACTION_SEND` si solo va el
  diagnóstico) con el proveedor propio `ShareExportProvider` (authority
  `primigenum.blood.keyboard.share`, `exported=false`, `grantUriPermissions=true`,
  `type=text/plain`, solo lectura de esos dos nombres). **Exportar diagnóstico** pide
  aceptar el aviso de texto plano sin cifrar (solo códigos, importes técnicos y
  contadores agregados del diccionario `user_lexicon_words`/`len1to4`/`len5to6`/
  `len7to8`/`len9plus`, siempre solo dígitos y nunca palabras) y abre el selector SAF
  (`bloodboard-diagnostico.txt`, cabecera
  `bloodboard-diag-v1`). **Exportar trazas** pide el mismo aviso (cualquiera podrá
  leer lo escrito) y, si no hay eventos, avisa sin crear fichero; si hay, abre SAF
  (`bloodboard-trazas.jsonl`, JSONL `bloodboard-traces-v2`). **Borrar** pide
  confirmación y borra el diagnóstico y las trazas guardados en el móvil (también la
  memoria del teclado) sin tocar diccionarios, aprendizaje ni ajustes. Al final, el
  interruptor **Grabar trazas de escritura (incluye lo que escribes)** está
  desactivado por defecto; al activarlo pide confirmación de que se guardarán en el
  móvil, en texto plano sin cifrar, los caracteres, palabras, composiciones,
  sugerencias y predicciones (en campos de contraseña no se graba), y se aplica al
  instante en el teclado; desactivarlo detiene la grabación sin confirmación. Los
  datos viven solo en `filesDir/teclado_blood/diag/events.tsv` (diagnóstico: códigos
  `DiagEvent` e enteros, máximo 500 eventos / 64 KiB) y
  `filesDir/teclado_blood/traces/traces.jsonl` (trazas opt-in: máximo 20 000
  eventos / 8 MiB, campos de texto truncados). El formato v2 mantiene `START`,
  `LETTER`, `BOUNDARY`, `BACKSPACE`, `CHIP`, `ADD_WORD`, `COMMIT`, `SELECTION` y
  `STOP` (con `reason` `field_end` al cerrar campo, `disabled` al desactivar las
  trazas o `destroy` al destruir el servicio) y añade `RESULT` (fin de petición al
  motor con `request`, `request_id`, `latency_ms`, `outcome`
  `ok`/`stale`/`error`/`cancelled`, palabra, composición y chips mostrados) y
  `HOST` (resultado de operaciones al host: `chip_apply`, `sync_composition` o
  `reset_composition`, con `ok`, fallo e importe). Cada chip de las trazas lleva
  `origin` (`pack`, `user`, `learned` o `unknown`; ausente en trazas viejas o un
  `ADD_WORD` = `unknown`), y `BOUNDARY`/`COMMIT` llevan `word` con la palabra
  comprometida (antes de limpiar la composición). `RESULT`,
  `HOST` y `STOP` no releen el campo ni guardan texto nuevo. Un fichero
  `bloodboard-traces-v1` se sigue leyendo y se reescribe como v2 en el siguiente
  volcado; el volcado es diferido (750 ms) y en segundo plano, con escritura
  atómica e incremental.
- **Toque y simbolos**: cada tecla captura tambien el hueco hasta la mediatriz con
  la vecina (sin zonas muertas) y las teclas de borrar y de cambio de simbolos
  conservan su ancho al pasar a simbolos. El teclado de simbolos tiene 2 paginas:
  la pag. 1 (`?123`) muestra digitos `0-9`, `@ # & - _ + ( ) / <moneda>`,
  `=\< * " ' : ; ! ? Borrar` y la fila inferior; la pag. 2 (`=\<`) muestra
  `% [ ] { } < > = \`, ``~ ` | ^ ° •``, `123 ÷ × √ π ¿ ¡ Borrar` y la fila
  inferior. Mantener pulsado `?` o `!` ofrece `¿` y `¡`; al volver a letras se
  reinicia a la pag. 1.
- **Moneda**: la pag. 1 tiene una sola tecla de moneda al final de la fila 1
  (`@ # & - _ + ( ) / <moneda>`, junto al borde derecho; etiqueta e inserción de la
  moneda predeterminada: `€` EUR por defecto, `$` USD, `£` GBP o `¥` JPY). Se ve
  como tecla dorada propia en ambos temas (`#FFD166` con texto oscuro `#0A0A0A` y
  borde `#FFF1C1`; pulsada en ámbar oscuro `#E0A82E`, fondo sólido sin revelado
  rojo) para que se note que es de monedas, sin alterar el estilo del resto de
  teclas. Al pulsarla inserta la moneda predeterminada; al mantenerla pulsada abre
  un popup con las 4 monedas (`€`, `$`, `£`, `¥`) con la activa primera y cabe
  desde 320dp aunque la tecla esté en el borde derecho; deslizar y soltar una
  alternativa inserta esa moneda sin cambiar la predeterminada, y soltar sin
  deslizar inserta la predeterminada. La pag. 2 ya no muestra `$`, `£` ni `¥`.
  En Ajustes -> **TECLADO**, tras **Tecla de idioma** y al final de la sección
  (corrección automática, sugerencias, tecla de idioma y moneda), la fila
  **Moneda** muestra el valor actual y abre un diálogo de opción única con las 4
  monedas (`€`, `$`, `£`, `¥`); la elección se guarda en
  `shared_prefs/bloodboard_settings.xml` (clave `currency`, valores
  `eur`/`usd`/`gbp`/`jpy`) y se aplica al teclado en vivo sin recrear Ajustes;
  datos antiguos sin la clave o con valores desconocidos usan `€`.
- **Tecla de idioma**: muestra u oculta la tecla ES/EN/RU de la fila inferior.
- **APARIENCIA**: sección tras **DICCIONARIOS**, reúne **Tema** (Blood oscuro o
  Clásico, segmento en fila), **Forma de teclas** (Gota, Cuadrado o Redondo,
  segmento compartido por ambos temas) y dos filas, **Color de acento** y **Color
  de la letra**; TECLADO no contiene Tema ni Forma. Cada fila muestra una muestra,
  el hex guardado del tema activo o «Por defecto» si no hay override y un chevron;
  tocarla abre directamente el diálogo **Color de acento** o **Color de la letra**
  (ya no hay botón **Elegir color** ni **Restablecer** en línea): preview en vivo
  (con ambos colores guardados), rueda de color, deslizador **Brillo** (0-100),
  muestra con el hex, **Restablecer** (borra solo el color del tema y la fila
  activos y vuelve al valor por defecto; en el diálogo de letra se rotula
  **Restablecer letra**) y **Hecho**. Cada tema
  recuerda sus dos colores al alternar Tema (`border_color_blood`/`border_color_classic`
  para el acento y `text_color_blood`/`text_color_classic` para la letra en
  `bloodboard_settings`, `#RRGGBB` en mayúsculas; sin clave o inválido se usa el
  valor del tema). El cambio se guarda al soltar la rueda o el brillo, al
  Restablecer y al cerrar; abrir y cerrar el diálogo con BACK o tocando fuera sin
  cambiar nada no crea claves. Los botones Restablecer y Hecho quedan siempre
  visibles, también en pantallas cortas u horizontales, con el cuerpo desplazable.
  El **color de acento** cambia los bordes de teclas (letras, funcionales, capas,
  Enter, Shift), las pulsadas y el borde de los popups, y también los rellenos de
  las teclas funcionales, capas, Enter, Shift (una vez/pulsada), chip pulsado, fila
  seleccionada de menú/popup y el texto de corrección de la franja; en Blood los
  bordes derivados se aclaran un 15% hacia blanco y el revelado va del color elegido
  al aclarado; en Clásico solo se aclara la pulsada. Si hay acento pero no color de
  letra, los textos sobre rellenos tintados eligen blanco o negro por mayor
  contraste; el **color de la letra** sobrescribe todos los textos de las teclas y
  manda sobre ese contraste automático. Sin overrides la paleta base no cambia
  (Clásico conserva pressed/popup rojos). No cambian los fondos de las teclas de
  letras, la tecla de moneda dorada, la línea de la franja de sugerencias ni los
  textos de popups/menú; el teclado aplica los cambios en vivo.
- **DICCIONARIOS y multi-diccionario**: se pueden instalar y habilitar varios
  packs a la vez; solo el pack activo alimenta predicciones, sugerencias,
  autocorrección, siguiente palabra y aprendizaje (`enabled_packs` guarda los
  habilitados como CSV y `active_pack` el activo; sin `enabled_packs` previo solo
  queda habilitado el activo). La sección muestra el hero `EN USO` con el pack
  activo y las filas de los packs instalados en orden de catálogo: insignia de dos
  letras, estado (En uso, Habilitado o Deshabilitado), interruptor para habilitar
  o deshabilitar (deshabilitar el último habilitado se rechaza), **Usar ahora** en
  los habilitados no activos, chevron al detalle del pack (Id, Versión, Tamaño,
  Licencia, Origen, Atribución, Estado, interruptor **Habilitar**, **Usar ahora**,
  **Abrir web**, **Página** y **Borrar diccionario** con confirmación) y **Importar
  diccionario** con el selector SAF. Importar un pack lo habilita y conserva el
  activo previo (solo pasa a activo si no había otro activo); borrar o deshabilitar
  el activo pasa el activo al siguiente habilitado. El rojo de palabra desconocida,
  «Nueva», `+ Añadir`, el menú y la promoción consultan todos los packs instalados
  (índice `InstalledKnownWords`), aunque solo el activo prediga: una palabra
  conocida por otro pack instalado no sale en rojo ni ofrece añadirse.
  **Mantener pulsado el espacio** abre el selector de los diccionarios habilitados
  cuando hay más de uno (con una fila **Cambiar de teclado** solo si hay otro
  teclado habilitado); con cero o uno abre el selector de teclado del sistema si
  hay otro teclado y, si no, no hace nada. La tecla de idioma visible
  (`ES`/`EN`/`RU`) cicla igual entre los habilitados y, mantenida pulsada, abre el
  selector de teclado del sistema si hay otro teclado.
- **CREDITOS Y LICENCIAS**: pantalla hija (fila de **SISTEMA**) con la versión,
  atribución, privacidad y el botón **Licencias** con los textos completos de las
  licencias incluidas.
- Mantener pulsada una letra con alternativas (por ejemplo `a`) muestra un popup
  con tildes; mantener pulsado **Intro** muestra un popup con **Ajustes**; mantener
  pulsado el espacio abre el selector de diccionarios habilitados si hay más de uno
  o, si no, el selector de teclado del sistema si hay otro teclado; deslizar sobre
  el espacio mueve el cursor; mantener pulsado borrar repite.
- **Ajustes**: se abre solo desde el popup de **Intro** (mantener pulsado); la
  franja de sugerencias no tiene boton de engranaje y los chips usan todo el ancho.
  El panel tiene barra superior `AJUSTES` con la versión de la app a la derecha
  (p. ej. `v0.2.2-blood`, de `appVersion()`), sin botón compartir; el botón
  etiquetado **Compartir diagnóstico y trazas** está solo en la pantalla hija
  **DIAGNÓSTICO**; hero `EN USO`, la tarjeta **CAMPO DE PRUEBAS** (entre el hero
  y TECLADO) con el campo «Escribe aquí para probar el teclado» para probar el
  teclado y las sugerencias dentro de Ajustes (el texto se conserva al cambiar de
  pantalla dentro de Ajustes y la ventana se encoge para dejar ver el campo sobre
  el teclado), las secciones TECLADO, DICCIONARIOS,
  APARIENCIA, APRENDIZAJE Y PALABRAS y SISTEMA, y el pie `BLOODBOARD · PRIMIGENUM`;
  las filas abren pantallas hijas con cabecera de volver (detalle de diccionario,
  Mi diccionario, Palabras aprendidas, Diagnóstico y trazas, Créditos y
  licencias).

### Prueba en movil (0.1.33-blood)

Pasos manuales para validar la entrega en un dispositivo `arm64-v8a` (Android 9+):

1. Instala `bloodboard-0.1.33-blood.apk` (con ADB o manualmente) y activa
   BloodBoard como teclado. En Ajustes -> pack ES debe aparecer `Instalado 0.2.3`.
2. Escribe `hol` en un campo de texto y comprueba que la franja muestra `hola` en
   el hueco central; escribe `hola q` y `hola que t` para ver los prefijos de la
   palabra actual (`qué`/`tal` y demas) en el centro y a la izquierda segun
   `placeInSlots` (no son chips de palabra nueva). Toca un hueco vacio: no debe
   cambiar nada.
3. Pulsa `?123`: la pag. 1 muestra digitos, `@ # & - _ + ( ) /` y al final de la
   fila (junto al borde derecho) la tecla de moneda dorada con `€` por defecto, y
   `=\< * " ' : ; ! ? Borrar`; pulsa `=\<` y comprueba la pag. 2
   (`% [ ] { } < > = \`, ``~ ` | ^ ° •``, `123 ÷ × √ π ¿ ¡ Borrar`) sin `$`, `£`
   ni `¥`. Mantener pulsado `?` y `!` debe ofrecer `¿` y `¡`. Pulsa `ABC` y vuelve
   a `?123`: debe abrirse de nuevo en la pag. 1.
4. Con la moneda predeterminada `€`, la tecla de moneda del final de la fila 1
   debe verse dorada con simbolo oscuro en los temas Blood y Clasico (fondo
   solido, borde dorado claro, sin el revelado rojo de las demas teclas en Blood)
   y, al pulsarla, cambiar a ambar oscuro e insertar `€` (la moneda
   predeterminada); el resto de teclas conserva su estilo.
5. Mantén pulsada la tecla de moneda (en el borde derecho): debe abrirse un popup
   con `€`, `$`, `£` y `¥`, con la moneda activa (`€`) en primera posicion y dentro
   de la pantalla en un ancho de 320dp.
6. Sin levantar el dedo, desliza hasta otra moneda del popup (por ejemplo `$`) y
   suelta: debe insertar `$` sin cambiar la moneda predeterminada (la tecla sigue
   mostrando `€`).
7. Mantén pulsada la tecla de moneda y suelta sin deslizar: debe insertar la
   moneda predeterminada (`€`).
8. Abre Ajustes -> **TECLADO** -> **Moneda predeterminada** (tras **Tecla de
   idioma**; Tema está en **APARIENCIA**) y elige otra moneda (por ejemplo
   `Dólar ($)`): la etiqueta
   e inserción de la tecla de moneda y su popup deben cambiar en vivo sin cerrar
   Ajustes; cierra Ajustes y reinicia la app o el IME (por ejemplo cambia de app y
   vuelve): la moneda elegida sigue seleccionada y persiste.
9. Con datos antiguos sin la clave `currency` (o un valor desconocido) la moneda
   predeterminada debe ser `€`; comprueba que la pag. 2 ya no muestra `$`, `£` ni
   `¥`.
10. Escribe `Xkopr` en un campo de texto: la franja debe mostrar `+ Añadir «Xkopr»`
    en el hueco central cuando es el unico chip (o en el hueco libre si comparte
    franja con el motor), si el motor no lo conoce y hay sitio. Tocalo y comprueba
    que el texto y el cursor no cambian; despues de añadirlo, la palabra deja de
    ofrecer correccion y aparece como prefijo al teclearla.
11. Escribe `Holanque`: deben verse a la vez el chip `Hola que` (split, al centro)
    y `+ Añadir «Holanque»` (a la derecha), sin desplazar ninguno. Toca `Hola que`
    y comprueba que reemplaza la palabra por `Hola que`.
12. Prueba errores de una letra antes de añadir `Holanque` al diccionario:
    `holanque` -> chip `hola que`, `HOLANQUE` -> `HOLA QUE`, `holque` y `holsque`
    (y `holaquw`, `holaqeu`) -> `hola que`. Prueba los negativos `holaqu`, `holaq`,
    `HolaNque` y `holanque1`: no deben mostrar chip de split `Hola que`. Tocar un
    chip de split no autocorrige al pulsar espacio.
13. Vuelve a escribir `Holanque`, toca `+ Añadir «Holanque»` y comprueba que el
    texto y el cursor no cambian; la palabra queda en MI DICCIONARIO y ya no
    ofrece split al teclearla.
14. Comprueba la convivencia con el motor: con 2 chips del motor (correccion,
    split o prefijo) el primero va al centro, el segundo a la izquierda y
    `+ Añadir` ocupa la derecha sin mover los existentes; con 0 chips del motor
    `+ Añadir` queda en el centro. Un prefijo `P` ya no suprime `+ Añadir`. Con 3
    chips del motor se conservan los 3 y no aparece `+ Añadir`.
15. Sin pack activo, teclear una palabra desconocida no debe mostrar `+ Añadir`
    (ni chip muerto) y debe verse el aviso `NO_DICTIONARY`; con pack activo y el
    motor no listo (`READY` falso) la franja queda vacia, sin chips ni aviso.
16. Abre Ajustes -> **MI DICCIONARIO**: debe listar `Xkopr` y `Holanque`; prueba
    `Borrar` sobre `Xkopr` (desaparece) y conserva `Holanque` para los pasos
    siguientes (no pulses `Borrar todo` todavia).
17. Escribe frases normales (por ejemplo `hola que tal`), pulsa un chip de
    prediccion y despues abre Ajustes -> **APRENDIZAJE LOCAL**: el resumen debe
    mostrar `N palabras · M contextos · 4000 máximo · se limpian solas tras 90 días
    sin uso`; la lista de palabras aprendidas debe estar oculta y el interruptor
    **Mostrar palabras aprendidas** desactivado por defecto, con **Exportar** e
    **Importar** siempre visibles y `Borrar todo` visible porque hay filas.
18. Activa **Mostrar palabras aprendidas**: debe aparecer la lista con `Borrar` por
    palabra; cierra y reabre Ajustes y comprueba que vuelve desactivado (no
    persiste) mientras el aprendizaje sigue activo.
19. Con palabras en MI DICCIONARIO pulsa **Exportar**, acepta el aviso de texto
    plano sin cifrar y elige Descargas en el selector del sistema: debe guardarse
    `bloodboard-es-diccionario.txt` (pack ES) y verse `Diccionario exportado: N
    palabras`, sin pedir permisos de almacenamiento.
20. Pulsa **Importar** en MI DICCIONARIO y elige `bloodboard-es-diccionario.txt`:
    debe mostrar una confirmacion con recuentos (añadidas / ya existentes / no
    validas / total). Cancela y comprueba que no cambia nada; repite aceptando y
    comprueba que el total no se duplica ni se recorta.
21. En APRENDIZAJE LOCAL pulsa **Exportar**, acepta el aviso y guarda
    `bloodboard-es-aprendizaje.tsv` (TSV con cabecera `blood-learning-v2`);
    despues **Importar** ese mismo fichero: confirmacion con recuentos (filas
    nuevas / actualizadas / total) y sin cambios si cancelas; al aceptar no debe
    duplicar filas.
22. Importa un `.tsv` de aprendizaje con cabecera incorrecta, mas de 4 MiB o mas de
    20 000 lineas: debe fallar con error y dejar los datos del pack sin cambios.
23. Con **Mostrar palabras aprendidas** activo, pulsa `Borrar` en una palabra
    aprendida: desaparece y deja de aprenderse (vuelve a escribirla en contexto y
    comprueba que no reaparece); `Borrar todo` limpia filas y lista negra y la
    palabra puede volver a aprenderse.
24. Con `Holanque` en MI DICCIONARIO, escribe frases normales y pulsa un chip de
    prediccion para tener filas en APRENDIZAJE LOCAL; pulsa
    `Borrar todo` en MI DICCIONARIO con confirmacion: se vacia solo el diccionario
    y APRENDIZAJE LOCAL conserva sus filas; vuelve a anadir una palabra con
    `+ Añadir` (por ejemplo `Xkopr`), pulsa `Borrar todo` en APRENDIZAJE LOCAL y
    comprueba que el diccionario la conserva. Desactiva **Sugerencias** y comprueba
    que desaparecen los chips (incluido `+ Añadir`) y el aprendizaje; tras
    desinstalar la app deben desaparecer `lexicon.txt`, `learning.tsv` y
    `learning_blocklist.txt`.
25. Ninguna operacion de Exportar/Importar debe pedir permisos de almacenamiento
    (usa el selector SAF) y `aapt2 dump permissions` sigue mostrando solo
    `package: primigenum.blood.keyboard` (0 permisos).
26. Correccion contextual corta (pack ES 0.2.3): escribe `Hola que tsl`; la franja
    debe mostrar `tal` (centro) y `+ Añadir «tsl»` (derecha) si `tsl` es
    desconocida y hay hueco. Toca `tal`: el texto queda `Hola que tal ` con el
    cursor al final. Repite con `Hola que Tsl` -> chip `Tal`; `no entiendo por qe`
    -> chip `que`; `eso es mu raro` -> chip `muy`; `me boy a casa` -> chip `voy`.
27. Contexto real y negativos: escribe `boy` tras `yo`: la franja muestra `soy` y
    `voy` (`soy` primero por el peso del corpus `yo soy` 414 frente a `yo voy`
    62); tras `me`, `boy` muestra `voy` como top. Teclea `tsl` sin contexto o
    `tsl zzz`: no debe aparecer `C`. Con `hola si que tal` no hay chips `C`.
28. Umbral y autocorreccion: activa **Aplicar corrección automática** y escribe
    `Hola que tsl`: al pulsar espacio o signo la palabra corta con chip `tal` no
    se autocorrige (estas correcciones llegan con `auto=false`; la autocorreccion
    automatica en frontera exige 4 caracteres).
29. Espacio o signo sin doble espacio: escribe `Holanque,` y coloca el cursor
    justo antes de la coma; toca el chip de split `Hola que`: el texto queda
    `Hola que,` (sin espacio doble). Al final de `Holanque`, el chip deja
    `Hola que ` con un unico espacio final.
30. Cursor a mitad de palabra: escribe `Hola que tsl`, mueve el cursor con las
    flechas o deslizando el espacio a mitad de `tsl`: los chips desaparecen y el
    texto no cambia; vuelve al final y comprueba que reaparecen `tal` y
    `+ Añadir «tsl»`, y que tocar `tal` deja `Hola que tal `.
31. Seleccion: selecciona `Hola` en `Hola que tsl`: los chips desaparecen; toca la
    zona donde estaba un chip y el texto y la seleccion no deben cambiar. Colapsa
    la seleccion al final de `tsl`: la franja recalcula `tal` y `+ Añadir «tsl»`.
32. Rollback: instala la APK de una version anterior (mismo certificado) con
    `adb install -r -d` si necesitas volver atras; desinstalar borra ajustes, packs
    y datos de usuario.
33. Prefijo sin composicion: escribe `deber`, borra una letra (por ejemplo `r` con
    Borrar) y vuelve a teclearla; con el pack ES activo la franja debe ofrecer
    `deberías` como prefijo. Tocalo y comprueba que el campo queda `deberías `
    (con un espacio final) y no `deberdeberías`.
34. Repite la secuencia tras perder la region de composicion (cambia de campo y
    vuelve, o mueve el cursor al final y teclea): al tocar el chip `deberías` el
    resultado sigue siendo `deberías ` sin duplicar la palabra, y al teclear la
    letra nueva las sugerencias siguen partiendo de la palabra completa.
35. Prefijo en palabra corta conocida: escribe `hol`, comprueba el chip `hola` y
    tocalo: debe reemplazar `hol` por `hola ` (sin `holhola`). Escribe `hola` y
    toca otro chip de prefijo si aparece (por ejemplo `holanda` tras contexto):
    tampoco debe duplicar la palabra.
36. Casos que no reemplazan: con `hola` confirmado, coloca el cursor a mitad de
    palabra y comprueba que desaparecen los chips y no se sustituye nada; con una
    seleccion activa, tocar cualquier zona de chip no cambia el texto.
37. Foco y `restarting`: con una palabra en composicion cambia de aplicacion y
    vuelve al mismo campo: la palabra y las sugerencias deben seguir disponibles
    (si el campo cambia, la composicion se reinicia y no se mezcla con la
    anterior).
38. Abre Ajustes y baja a **APARIENCIA**: comprueba Tema (Blood activo /
    Clásico), «Personalización de «Blood»» con dos filas **Color de acento**
    (muestra roja, «Por defecto», botón Elegir color) y **Color de la letra**
    («Por defecto», botón Elegir color), y Forma de teclas
    (Gota/Cuadrado/Redondo). Sin overrides no aparece «Restablecer» en línea.
    TECLADO no muestra Tema ni Forma; Moneda predeterminada sigue en TECLADO
    tras Tecla de idioma.
39. Toca **Elegir color** en Color de acento: se abre el diálogo Color de
    acento con preview en vivo, rueda, Brillo, muestra y hex, y los botones
    Restablecer y Hecho visibles sin hacer scroll (prueba también con el teclado
    visible o en horizontal). Cambia con la rueda y/o Brillo: la preview y el hex
    cambian en vivo y se guardan al soltar; toca Hecho y comprueba que la fila
    muestra el hex, la muestra y el botón Restablecer en línea, y que el teclado
    Blood usa ese acento en bordes (letras, funcionales, Enter, Shift, popups) y
    en rellenos de teclas funcionales, capas, Enter, Shift, chip pulsado y fila
    seleccionada del menú; la tecla de moneda dorada y la línea de la franja no
    cambian.
40. Toca **Elegir color** en Color de la letra y prueba el diálogo Color de la
    letra (preview con los dos colores, **Restablecer letra**, Hecho): elige un
    color y ciérralo; los textos de las teclas cambian en vivo, incluidos los que
    antes elegían blanco o negro por contraste automático, mientras los textos de
    popups/menú y la franja conservan su estilo. Restablece la letra (fila o
    diálogo) y comprueba que vuelven los textos del tema o el contraste automático
    del acento; vuelve a elegir un color de letra distinto y ciérralo para
    comprobar su persistencia en el paso 42.
41. Cambia a Tema **Clásico**: las filas pasan a «Clásico» con «Por defecto»
    (los colores de Blood se conservan). Elige un acento distinto y restáuralo con
    Restablecer: desaparece `border_color_classic` de
    `shared_prefs/bloodboard_settings.xml` y se conserva `border_color_blood`;
    toca Hecho y comprueba el teclado Clásico con su paleta.
42. Vuelve a Tema **Blood**: las filas siguen mostrando los hex guardados
    (persistencia por tema) y el teclado los aplica; restablece ambos y comprueba
    que se borran `border_color_blood`/`text_color_blood` y vuelve la paleta base
    (sin override Clásico conserva pressed/popup rojos).
43. Abre un diálogo y ciérralo con BACK (o tocando fuera) sin tocar rueda ni
    Brillo: no se crean claves `border_color_*` ni `text_color_*` ni cambia la
    apariencia. Comprueba que cada tema recuerda sus dos colores al alternar Tema
    y que ningún cambio altera la tecla de moneda ni la franja.
44. Abre Ajustes y comprueba que tras **APRENDIZAJE LOCAL** y antes de **CREDITOS**
    aparece la tarjeta **DIAGNÓSTICO** con su introducción, el resumen
    `Diagnóstico: N eventos / B` y `Trazas: desactivadas · N eventos / B`, los
    botones **Exportar diagnóstico**, **Exportar trazas**, **Compartir diagnóstico
    y trazas** y **Borrar**, y al final el
    interruptor **Grabar trazas de escritura (incluye lo que escribes)** desactivado.
45. Pulsa **Exportar diagnóstico**, acepta el aviso de texto plano y elige Descargas
    en el selector SAF: debe guardarse `bloodboard-diagnostico.txt` con cabecera
    `bloodboard-diag-v1` (líneas de versión/API/ABI/pack/motor, contadores
    `user_lexicon_*` solo dígitos y eventos TSV con código enum e importes), sin
    ningún texto tecleado, y verse `Diagnóstico
    exportado: N eventos`. Cancela el aviso y comprueba que no se crea fichero.
46. Con las trazas desactivadas, escribe algo y pulsa **Exportar trazas**: debe
    avisar de que no hay trazas que exportar sin abrir el selector. Activa
    **Grabar trazas de escritura**: debe pedir confirmación de texto plano; cancela
    y comprueba que el interruptor vuelve a desactivado; vuelve a activarlo y acepta
    (cambia a `Trazas: activadas`). Escribe unas palabras y toca un chip, abre un
    campo de contraseña y escribe, vuelve a un campo normal y escribe algo más.
47. Pulsa **Exportar trazas**, acepta el aviso y guarda
    `bloodboard-trazas.jsonl`: debe ser JSONL con primera línea `format`
    `bloodboard-traces-v2` y eventos con `START`, `LETTER`, `CHIP`, `COMMIT`,
    `BOUNDARY` y `RESULT` (latencia y resultado de cada petición, con chips
    mostrados y su `origin`) y `HOST`
    (resultado de aplicar chips o sincronizar composición); al salir del campo debe
    aparecer `STOP` con `reason` `field_end`, al desactivar el interruptor `STOP`
    con `reason` `disabled` y al destruir el servicio (`onDestroy`, tras
    `SERVICE_DESTROY`) `STOP` con `reason` `destroy`; el texto del campo normal
    aparece en las trazas, pero nada escrito en el campo de contraseña debe aparecer
    (en campos de contraseña o con `IME_FLAG_NO_PERSONALIZED_LEARNING` no se graba
    ni se emite `START`/`STOP`). Si ya existía un `traces.jsonl` v1, se carga y se
    reescribe como v2 en el siguiente volcado. Desactiva el interruptor y comprueba
    que la grabación se detiene sin confirmación.
48. Pulsa **Borrar**, cancela y comprueba que los resúmenes no cambian; repite
    aceptando: deben quedar a cero `events.tsv`/`traces.jsonl` sin tocar
    diccionarios, aprendizaje ni ajustes, y tras teclear de nuevo los resúmenes
    vuelven a crecer sin recuperar los datos borrados. Desinstala la app y
    comprueba que también desaparecen `diag/events.tsv` y `traces/traces.jsonl`.
49. Chip en WhatsApp: en una conversación escribe `Por cuerto` (con el pack ES
    activo y `cuerto` desconocida) y toca el chip de corrección `cierto`: el campo
    debe quedar `Por cierto `, sin palabra duplicada ni restos de composición; repite
    en otros campos (notas, navegador) y comprueba que el chip `PREFIX` sigue
    reemplazando la palabra sin duplicarla.
50. Tecleo rapido: escribe varias frases seguidas rapido en un campo normal
    (incluido cambiar de app y volver): no debe haber bloqueos visibles, ni letras
    perdidas o duplicadas, ni retrocesos del cursor; las sugerencias pueden llegar
    con retraso pero el texto tecleado se conserva.
51. Rojo persistente y menú al tocar: escribe una palabra desconocida en un campo
    normal (por ejemplo `xqwerty` con el pack ES): en la franja debe verse el
    subrayado rojo ondulado y, en apps que respetan spans, el texto de la
    composición se ve subrayado y en rojo. Al confirmarla con espacio, signo o
    Enter, en apps que conservan spans, la palabra confirmada sigue en rojo.
    Toca dentro de la palabra marcada: el cursor debe ir al final y abrirse el
    menú de la palabra confirmada; un toque en la posición exacta del cursor
    actual no cambia la selección y no abre el menú. Toca `Desistir` y comprueba
    que el texto y el rojo no cambian; vuelve a tocarla y aplica una corrección
    o `Añadir`: la palabra se reescribe en plano y el rojo desaparece. Al
    corregir la palabra o añadirla desaparece la marca. En campos de contraseña
    o con `noSuggestions` no debe aparecer ninguno de los dos. Comprueba también
    que mover el cursor o cambiar de app no deja una composición residual ni
    corrompe texto.

## Privacidad

- El manifiesto no declara ningun permiso; `aapt2 dump permissions` solo muestra
  `package: primigenum.blood.keyboard`. No existe `INTERNET`, asi que el sandbox de
  Android impide cualquier conexion de red de la app.
- No hay telemetria, analitica, informes de fallos ni subida automatica de datos:
  todo lo que sale del dispositivo (packs desde el navegador, exportaciones por el
  selector SAF y el diagnóstico y las trazas compartidos por el selector del sistema
  tras el aviso de texto plano) lo decides tu; nada sale sin tu accion. BloodBoard
  no usa red.
- El diagnóstico técnico local está siempre activo y **no guarda tu texto**: solo
  códigos de evento (`DiagEvent`: inicio de app, motor no disponible, fallo de
  callback del editor, fallo de importación/exportación, etc.) e importes enteros,
  en `filesDir/teclado_blood/diag/events.tsv` (`bloodboard-diag-v1`, máximo 500
  eventos / 64 KiB). No contiene rutas ni mensajes de excepción.
- Las trazas de escritura son **opt-in y están apagadas por defecto** (interruptor
  en Ajustes -> **DIAGNÓSTICO**, clave `diag_traces_enabled`). Al activarlas se pide
  confirmación y se guardan solo en el móvil, en texto plano sin cifrar, lo que
  escribes (texto antes/después del cursor, palabra y composición en curso) junto con
  el estado de sugerencias, las predicciones mostradas y el resultado/latencia de las
  peticiones al motor y de las operaciones sobre el campo, en
  `filesDir/teclado_blood/traces/traces.jsonl` (`bloodboard-traces-v2`, máximo
  20 000 eventos / 8 MiB, truncado de campos; un fichero v1 se lee y se reescribe
  como v2). En campos de contraseña o con
  `IME_FLAG_NO_PERSONALIZED_LEARNING` la grabación se suprime por completo (sin
  eventos ni flush mientras el campo siga enfocado). Las trazas se exportan o
  comparten solo a mano: **Exportar trazas** por el selector SAF
  (`bloodboard-trazas.jsonl`, con aviso de texto plano) o
  **Compartir diagnóstico y trazas** por el selector del sistema desde
  `cacheDir/share/`; se borran desde Ajustes (también la memoria del teclado) y
  nunca se suben.
- El aprendizaje local y la personalizacion del motor solo se activan con
  **Aprender de cómo escribes** (`learning_enabled`, activado por defecto). En
  campos de contraseña (`password`, `visible_password`, `web_password`,
  `number_password`) o con `IME_FLAG_NO_PERSONALIZED_LEARNING` no se aprende, no
  se promociona y el motor recibe `setPersonalization(false)`; al volver a un campo
  normal se restaura segun el interruptor. Otros campos restringidos que llegan
  con `noSuggestions` (email, URI) bloquean aprendizaje y sugerencias, pero la
  personalizacion solo depende de `learning_enabled`, `noPersonalizedLearning` y
  los campos de contraseña. Apagarlo no borra los datos.
- Los ajustes (`shared_prefs/bloodboard_settings.xml`), los packs importados
  (`filesDir/teclado_blood/lang/<id>/`), el diccionario de usuario
  (`lexicon.txt`), el aprendizaje local (`learning.tsv`), la lista negra de
  aprendizaje (`learning_blocklist.txt`) y el registro de promociones
  (`learning_promotions.tsv`) son locales; los cuatro ultimos viven en
  `filesDir/teclado_blood/user/<packId>/` (almacen privado de la app, por pack
  activo). `allowBackup=false`.
- La app no escribe en el diccionario personal de Android: no usa
  `WRITE_USER_DICTIONARY` ni ningun ContentProvider ajeno. El diccionario de
  usuario, el aprendizaje, la lista negra y las promociones se borran desde Ajustes
  (por palabra o por completo) y al desinstalar la app; no se comparten entre packs.
- Exportar diccionario, aprendizaje, diagnóstico o trazas (e importar diccionario o
  aprendizaje) usa el selector SAF del sistema y escribe texto plano sin cifrar en
  la ubicacion que elijas (puede estar en una nube o en otro dispositivo), con
  aviso y solo tras confirmar. **Compartir diagnóstico y trazas** escribe antes una
  copia en `cacheDir/share/` (privado) y la envia por el selector del sistema tras
  el aviso de texto plano. La app no usa red propia; la lista negra y las
  promociones no se exportan.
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
  (con `0.2.2-blood`: ES en `v0.2.4`, EN/RU en `v0.2.0`; con el
  `0.1.33-blood` historico: ES `v0.2.3`, EN/RU `v0.1.0`). Un
  import fallido no rompe el pack que ya estuviera instalado.
- **No hay sugerencias**: importa el pack ES (u otro); sin pack el teclado funciona
  para escribir pero sin sugerencias. Comprueba que **Sugerencias** esta activo y
  que hay un pack instalado en Ajustes. Con **Sugerencias** desactivado tampoco hay
  chips, chip `+ Añadir` ni aprendizaje local.
- **No aparece `+ Añadir` o no crece Palabras aprendidas**: el chip solo aparece si
  el token es valido (>=2 caracteres), el motor no lo conoce, hay motor listo
  (`READY`) y pack activo, **Sugerencias** esta activo, no llega
  `noSuggestions`/`noPersonalizedLearning` del campo y queda hueco entre los 3
  chips (los 3 chips del motor tienen prioridad y no se desplazan; un prefijo `P`
  ya no suprime `+ Añadir`). El aprendizaje solo
  actua con **Sugerencias** y **Aprender de cómo escribes** activos, fuera de
  seleccion, borrados, movimiento de cursor y campos de contraseña o con
  `noSuggestions`/`noPersonalizedLearning`.
  Los datos son por pack activo y se ven en las pantallas Mi diccionario y
  Palabras aprendidas de Ajustes.
- **Chip de prefijo que duplicaba la palabra**: corregido en `0.1.23-blood`; tocar
  un chip de prefijo sobre una palabra confirmada la reemplaza (no la duplica) y
  la readopcion de la palabra completa evita perder el contexto tras un callback
  atrasado del campo. Si ves `deberdeberías`, comprueba que la version instalada
  es `0.2.2-blood` (`versionCode 39`).
- **Chip que duplicaba texto o dejaba restos de composición en WhatsApp**: corregido
  en `0.1.28-blood`; el chip cierra la composición del host, comprueba cuánto borra
  y que el texto escrito coincide con lo esperado, restaura lo perdido si el campo
  borra de menos o de más y retira lo insertado si el host conservó una región más
  ancha. Si ves `Por cuertocierto` o restos al tocar un chip, comprueba que la
  versión instalada es `0.2.2-blood` (`versionCode 39`).
- **Tecleo con bloqueos o letras perdidas**: corregido en `0.1.28-blood`; la
  promoción al diccionario se hace en segundo plano (el hilo del teclado no espera
  al motor ni al disco) y los callbacks atrasados u offsets obsoletos del campo ya
  no descartan la composición válida. Si notas pausas o letras perdidas, comprueba
  que la versión instalada es `0.2.2-blood` (`versionCode 39`).
- **Tecleo con pausas con trazas activas o al borrar**: mejorado en `0.1.29-blood`;
  las lecturas del campo se reutilizan por accion (sin lecturas extra con trazas),
  la selección se pide acotada (sin ventanas de 1 M), el ack de selección propio es
  fast path y el aprendizaje/diagnóstico/trazas escriben en segundo plano sin
  bloquear el hilo del teclado. Si notas pausas al escribir, comprueba que la
  versión instalada es `0.2.2-blood` (`versionCode 39`).
- **Chip de prefijo igual a la palabra escrita**: corregido en `0.1.30-blood`; la
  franja ya no muestra ningun chip `PREFIX` igual a la palabra tecleada (el motor
  puede repetir la palabra exacta en `P`) y, con composicion activa, un `PREFIX`
  identico a la palabra se ignora sin borrar ni escribir, por lo que pulsar una
  prediccion identica ya no reinserta la misma palabra mas un espacio. El resto de
  predicciones `PREFIX` (incluidas tildes o erratas que no extienden la palabra)
  siguen insertando con composicion activa como en `0.1.29`, y sin composicion solo
  se reemplaza la palabra si el chip la extiende estrictamente. Si ves un chip que
  repite el texto, comprueba que la version instalada es `0.2.2-blood`
  (`versionCode 39`).
- **Subrayado rojo en el texto de otra app**: solo está garantizado en la franja
  del teclado (ondulado rojo). En el texto del host la app envía `UnderlineSpan` y
  `ForegroundColorSpan` con el color de peligro del tema, pero Android no da a un
  IME una API para pintar ondulado en otra app: algunos hosts ignoran los spans o
  dibujan su propio subrayado; no es un fallo de BloodBoard. Al confirmar una
  palabra desconocida la app envía esos mismos spans sobre la palabra y la
  recuerda en una memoria de sesión de 64 palabras (FIFO) para que el rojo
  persista si el host conserva spans en `commitText`; tocar una palabra marcada
  solo abre el menú si el host notifica el toque como una selección nueva
  (`onUpdateSelection`) y el cursor se coloca al final de la palabra. Si el host
  descarta los spans o no notifica el toque, no hay rojo persistente ni menú al
  tocar; no es un fallo de BloodBoard.
- **Emulador x86_64**: la prediccion real solo funciona en `arm64-v8a`; la APK
  release es `arm64-v8a` y el emulador x86_64 usa un stub sin prediccion. Para
  desarrollo usa la APK debug.
- **Desactivar el teclado**: elige otro teclado en Ajustes de Android o ejecuta
  `adb shell ime disable primigenum.blood.keyboard/.TecladoBloodService`.
- **Rollback**: no hay version anterior publicada; las actualizaciones futuras se
  instalan con `adb install -r -d <apk-anterior>` si el versionCode es menor.
  Desinstalar (`adb uninstall primigenum.blood.keyboard`) borra ajustes, packs
  importados, diccionario de usuario y aprendizaje local; avisa antes si lo haces
  en un dispositivo ajeno.
- **Limites conocidos**: no hay idiomas CJK (sin espacios) ni RTL; la latencia solo
  se ha medido en host x86_64, no en un dispositivo arm64 real; el teclado no
  predice en el emulador x86_64 (stub). El subrayado ondulado rojo solo está
  garantizado en la franja del teclado; en el texto del host el subrayado rojo y el
  rojo persistente al confirmar son best-effort (el host puede ignorar los spans) y
  el menú al tocar una palabra confirmada solo funciona si el host notifica el
  toque como selección nueva y se coloca el cursor al final de la palabra. El split
  tolerante a 1 errata solo
  actua sobre palabras desconocidas de 5 a 16 caracteres, 2 piezas y no autocorrige
  (`auto=false`), por lo que puede proponer splits en nombres propios o palabras
  extranjeras; las palabras conocidas no pasan. `ha funciona` no se corrige a
  `ha funcionado`: `funciona` es una palabra valida y el motor solo corrige palabras
  desconocidas; el pack actual no trae ese n-grama curado.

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
48 suites y 1209 tests por variante (los mismos en Debug y Release), y
`app/build/outputs/apk/debug/bloodboard-0.2.2-blood-debug.apk` (incluye
`arm64-v8a` y un stub x86_64 para emulador).

`assembleRelease` aplica R8 y shrink de recursos y exige la configuracion de firma
(4 propiedades de Gradle con la ruta al keystore y sus credenciales, declaradas en
`app/build.gradle.kts`; los valores viven fuera del repositorio). Sin ellas la
tarea falla a proposito para no publicar un APK sin firmar. La APK release se firma
con v2/v3 por el mantenimiento del proyecto; no se incluye keystore ni contrasena
en el repositorio. El APK 0.1.33-blood (`versionCode 34`) se verifico reproducible
byte a byte en una copia limpia (`./gradlew clean :app:assembleDebug
:app:assembleRelease --offline --no-build-cache --rerun-tasks`) y se publico como
asset del release `v0.1.0`. El APK 0.2.1-blood (`versionCode 38`) tambien se
verifico reproducible byte a byte en una copia limpia (sin `build/`, `app/build/`,
`.gradle/` ni `.kotlin/`, con `./gradlew :app:assembleRelease --offline
--no-build-cache --rerun-tasks`): el APK release y `mapping.txt` salen identicos a
los publicados (hashes en "Mediciones reales"). Para `0.2.0-blood` (`versionCode 37`)
no se ha rehecho la comprobacion de rebuild limpio byte-identico; hashes verificados
en "Mediciones reales". Para `0.2.2-blood` (`versionCode 39`) los gates Debug y
Release con `--rerun-tasks` pasaron verdes y el rebuild limpio en el arbol
(`./gradlew clean :app:assembleDebug :app:assembleRelease --offline
--no-build-cache --rerun-tasks`) dio los hashes de "Mediciones reales" para
release, `mapping.txt` y debug; no se ha repetido en copia sin `build/`. Las
mediciones de APK se toman siempre de builds limpios con `--no-build-cache
--rerun-tasks` (un empaquetado incremental del debug tras la build release
puede dejar hueco muerto en el zip).

### Reconstruir `libblood_jni.so` (NDK)

Gradle no compila codigo nativo: `libblood_jni.so` se reconstruye a mano con el NDK
r28c y la receta comentada en `jni/Android.mk`. Desde `teclado_blood_app/` con
`ANDROID_NDK_HOME` apuntando al NDK:

```sh
"$ANDROID_NDK_HOME/ndk-build" \
  NDK_PROJECT_PATH=. APP_BUILD_SCRIPT=jni/Android.mk APP_ABI=arm64-v8a \
  APP_PLATFORM=android-28 NDK_LIBS_OUT=<tmp>/arm64-libs-out \
  NDK_OUT=<tmp>/ndk-obj-arm64
cp <tmp>/arm64-libs-out/arm64-v8a/libblood_jni.so app/src/main/jniLibs/arm64-v8a/
```

`NDK_LIBS_OUT` debe quedar fuera de `app/src/main/jniLibs`: `ndk-build` r28c ejecuta
`clean-installed-binaries`, que borra `NDK_LIBS_OUT/<abi>/*` antes de instalar, y
eso eliminaria el prebuilt `libteclado_blood.so` que `LOCAL_SRC_FILES` lee de esa
carpeta. Se copia solo `libblood_jni.so`; la copia instalada de `libteclado_blood.so`
la reescribe `ndk-build` y no debe sustituir al prebuilt del motor.

## Estructura del repositorio

```text
app/src/main/java/primigenum/blood/keyboard/   IME, vista del teclado, modelo de layout,
                                               temas, ajustes, importador de packs, JNI,
                                               edicion/cursor/seleccion (EditorSession.kt),
                                               diccionario de usuario y aprendizaje local
                                               (SuggestionPolicy.kt, LearningPolicy.kt,
                                               LearningUndo.kt, UserLexiconStore.kt,
                                               LearningStore.kt,
                                               LearningBlocklistStore.kt,
                                               LearningFileGate.kt, LearningPersistence.kt,
                                               LearningPromotionStore.kt, UserDataManager.kt,
                                               UserDataTransfer.kt, PromotionQueue.kt)
                                               apariencia y colores de acento/letra por tema
                                               (BorderColorUi.kt, BorderPreviewView.kt,
                                               ColorWheelMath.kt, ColorWheelView.kt,
                                               DialogLayout.kt)
                                               diagnostico y trazas v1/v2 (DiagnosticLog.kt,
                                               TypingTrace.kt, TracePrivacy.kt)
                                               ventana del IME (ImeWindowGeometry.kt),
                                               personalizacion incremental (PersonalizationSync.kt)
                                               y compartir diagnostico/trazas (ShareExport.kt,
                                               ShareExportProvider.kt)
app/src/main/res/                               recursos, fuentes OFL, method.xml
app/src/main/assets/catalog.json                catalogo de packs embebido
app/src/main/assets/licenses/                   textos OFL y CC BY 2.0 FR
app/src/main/jniLibs/arm64-v8a/                 libteclado_blood.so (motor) y libblood_jni.so
app/src/debug/                                  DebugActivity y stub x86_64 para emulador
app/src/test/                                   tests JVM (JUnit 4), 48 suites / 1209 tests
                                                (incluye EditorSessionTest.kt,
                                                InstalledKnownWordsTest.kt,
                                                PackSelectionTest.kt,
                                                SpacePickerTest.kt,
                                                SettingsPackRowsTest.kt,
                                                SettingsTokensTest.kt,
                                                SentenceTypingTest.kt,
                                                SuggestionPolicyTest.kt,
                                                WordSessionTest.kt,
                                                LearningStoreTest.kt,
                                                LearningPromotionStoreTest.kt,
                                                PromotionQueueTest.kt,
                                                LearningPolicyTest.kt,
                                                LearningUndoTest.kt,
                                                UserDataManagerTest.kt,
                                                UserDataTransferTest.kt,
                                                LearningBlocklistStoreTest.kt,
                                                DiagnosticLogTest.kt,
                                                TypingTraceTest.kt,
                                                TracePrivacyTest.kt,
                                                K31ReadCacheTest.kt,
                                                K31ExtractSelectionTest.kt,
                                                K31LearningPersistenceTest.kt,
                                                ImeWindowGeometryTest.kt,
                                                PersonalizationSyncTest.kt,
                                                ShareExportTest.kt,
                                                ColorWheelMathTest.kt,
                                                BorderColorUiTest.kt,
                                                DialogLayoutTest.kt)
jni/                                            blood_jni.c, teclado_blood.h (C ABI con
                                                suggest_ex_ctx y las 6 funciones K14 de
                                                usuario/aprendizaje) y Android.mk
                                                (reconstruccion manual de libblood_jni.so con NDK
                                                y NDK_LIBS_OUT temporal)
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

El catalogo de `0.2.0-blood` apunta a los releases publicados `v0.2.4` (ES) y
`v0.2.0` (APK `0.2.0-blood` y packs EN/RU). Los pasos descargan esos releases; la
entrega local `bloodboard-0.2.0-blood.apk` (misma compilacion) es equivalente.

1. **Descargar los artefactos** en un directorio de trabajo vacio:
   `gh release download v0.2.4 -R primigenum/bloodboard -D bloodboard-v0.2.4` y
   `gh release download v0.2.0 -R primigenum/bloodboard -D bloodboard-v0.2.0`. Si
   no hay `gh`, descarga con `curl -fL -O <url>` las URLs de las tablas de arriba:
   la APK `bloodboard-0.2.0-blood.apk` (SHA-256
   `3a2d278d6cff53f5feeabf1d0f12a64cafc3c43626c4d16722183e680dbf554d`) y los zips
   `es-0.2.4.zip` (`v0.2.4`), `en-0.2.0.zip` y `ru-0.2.0.zip` (`v0.2.0`).
   Salida esperada: los ficheros existen con los tamanos exactos de las tablas.
2. **Verificar integridad**: `cd bloodboard-v0.2.0 && sha256sum -c SHA256SUMS`
   (salida esperada: las cuatro lineas `OK`: APK, `catalog.json`, `en-0.2.0.zip` y
   `ru-0.2.0.zip`) y en `../bloodboard-v0.2.4` las dos lineas `OK` (`catalog.json` y
   `es-0.2.4.zip`). Si algun hash falla, detente y reporta el fichero; no instales.
3. **Comprobar metadatos del APK** (opcional, sin dispositivo):
   `aapt2 dump permissions bloodboard-0.2.0-blood.apk` debe imprimir solo
   `package: primigenum.blood.keyboard`;
   `aapt2 dump badging bloodboard-0.2.0-blood.apk` debe contener
   `versionCode='37' versionName='0.2.0-blood'`, `minSdkVersion:'28'`,
   `targetSdkVersion:'35'` y `native-code: 'arm64-v8a'`.
4. **Si hay ADB y dispositivo arm64 autorizado** (`adb devices` muestra
   `<serial> device`): instala con `adb install -r bloodboard-0.2.0-blood.apk`
   (esperado `Success`), activa y selecciona el IME con `adb shell ime enable
   primigenum.blood.keyboard/.TecladoBloodService` y `adb shell ime set
   primigenum.blood.keyboard/.TecladoBloodService`, y confirma con
   `adb shell settings get secure default_input_method` (esperado
   `primigenum.blood.keyboard/.TecladoBloodService`). Si no hay dispositivo o ADB,
   salta al paso 5.
5. **Guiar al usuario en los pasos manuales** de la seccion "Instalacion manual":
   descargar la APK, permitir instalar apps desconocidas una vez, activar
   BloodBoard en Ajustes de Android y elegir BloodBoard como teclado, importar el
   pack ES desde Ajustes de BloodBoard -> Importar pack eligiendo `es-0.2.4.zip`
   (del release `v0.2.4`) y pulsar **Activo** en ese pack
   si no estaba activo. Comprobacion esperada: en Ajustes -> DICCIONARIOS aparece
   `Instalado 0.2.4` para Espanol, y al escribir `hol` en un campo de texto
   aparece `hola` en la franja de sugerencias. Escribe `Hola que tsl`: deben verse
   los chips `tal` y `+ Añadir «tsl»`; tocar `tal` deja `Hola que tal ` con el
   cursor al final.
6. **Importar el pack en el dispositivo** (si se opta por ADB): `adb push
   es-0.2.4.zip /sdcard/Download/es-0.2.4.zip` solo con confirmacion del usuario,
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
correccion > split > prefijo; con `Sugerencias` activo los chips se muestran sin
cambiar el texto y la autocorreccion automatica solo se aplica al pulsar espacio si
el usuario la activa, con `auto=1` en el top de correccion; Enter nunca autocorrige),
`suggest_ex_ctx` (variante contextual que recibe las dos palabras anteriores,
`prev1`/`prev2` en `SuggestionPolicy.ForWord` y en la clave de cache de
`BloodEngine`, fusiona prefijos por frecuencia con continuaciones de
bigrama/trigrama y anade correccion contextual `C` de palabras cortas de 2–3
escalares a 1 edicion con `auto=false`, p. ej. `Hola que tsl` -> `tal`, `qe`
tras `por` -> `que`, `mu` tras `es` -> `muy`, `boy` tras `me` -> `voy`; tras `yo`,
`boy` devuelve `soy`/`voy` por pesos del corpus) y prediccion de siguiente
palabra: por ejemplo `hola` + `q` -> chip `qué`, `hola que` + `t` -> `tal`,
next-word `hola` -> `qué` y `hola que` -> `tal`. El wire del motor añade al final el
origen del chip (`suggest_ex`/`suggest_ex_ctx`: `kind`, `text`, `score`, `auto`,
`origin`; `next_words`: `text`, `origin`; codigos `p` pack, `u` usuario, `l`
aprendido), que la app modela con `ChipOrigin`/`NextWord` y conserva en chips, menu
y trazas (`pack`/`user`/`learned`/`unknown`); una linea de 4 campos de un core viejo
o un `next_words` de 1 campo se acepta con `unknown`, y un codigo desconocido degrada
a `unknown`. Las palabras del usuario ademas pesan por recencia en el motor, se
eximen de `exact_priority` y entran en `next_words` y en `predict_folded_ctx`. La app pide correcciones desde 2
escalares (`MIN_CORRECTION_SCALARS`) y mantiene `MIN_AUTOCORRECT_LENGTH = 4`
para aplicar autocorreccion en frontera. El presupuesto de ediciones es 1 por
debajo de 4 escalares y 2 desde 4 (`BloodEngine.maxEditsForWord`); las `C` de 2
ediciones para 4+ escalares llegan con `auto=false` y solo se aplican al tocar (el
gate de `auto` sigue en distancia <=1). El cursor, la seleccion, la composicion
y los taps de chip se resuelven en `EditorSession` (logica pura con interfaces
`Editor`/`SuggestionEngine`): seleccion limpia chips, taps obsoletos no mutan
texto, `Replace` valida palabra anterior y no reemplaza con seleccion o a mitad
de palabra, evita doble espacio ante espacio/puntuacion y no sustituye palabras
de mas de 32 escalares. Un chip `PREFIX` sin composicion activa sobre una palabra
confirmada decide `Replace` validado (cursor a fin de palabra, texto previo
coincide, extension case-insensitive mas larga que la palabra y
`codePointCount <= 32`) y nunca `Insert`; la composicion local solo cuenta si
`textBeforeCursor(composition.length) == composition` y, verificada, el chip se
aplica cerrando primero la composicion del host (`finishComposingText`), borrando
con `deleteSurroundingText` solo si el texto termina en la palabra/composicion,
comprobando cuanto borro el host y restaurando lo perdido si borro de menos o de
mas, y verificando al escribir que el texto antes del cursor es el prefijo
esperado mas el chip; si el host conservo una region mas ancha y sustituyo texto
previo, retira lo insertado y restaura la ventana capturada antes de abortar. Si
`commitText` falla tras borrar, `Replace` restaura la palabra original e `Insert`
la composicion borrada; si `finishComposingText` falla o no se puede leer el texto
no se escribe hasta un callback autoritativo o hasta que una escritura posterior
acote la región con `setComposingRegion` aceptado. `onUpdateSelection` tolera
callbacks atrasados u offsets obsoletos conservando la composicion valida
(`CompositionSync.reconcileSelection`). `commitLetter` con
composicion vacia al final de una palabra real la readopta completa con
`setComposingRegion` + `setComposingText` (respaldo al comportamiento anterior si
el host no soporta la region, retirada si el host ignora la region y duplica la
letra, y recuperacion si `setComposingText` falla), de modo
que el motor recibe `ForWord` de la palabra completa; `deleteBackward` no es
optimista si `setComposingText` devuelve `false`, y `FieldStartTracker` no
resetea la composicion con `restarting` y la misma conexion. El subrayado rojo de
palabra desconocida en el host es best-effort (`UnderlineSpan` +
`ForegroundColorSpan` con `wordUnderline` del tema, verificado el texto antes del
cursor antes de reenviar); una letra que continua la palabra marcada conserva la
marca y su menu hasta el resultado del motor de la nueva composicion (conocida ->
plano, desconocida -> nueva marca), el subrayado de la composicion viva cubre la
continuacion, y al confirmar en frontera o con Enter con la peticion en vuelo se
envian los spans de la palabra confirmada completa y se mantiene la marca en una
memoria de sesion de 64 palabras FIFO; tocar una palabra marcada (solo via
`onUpdateSelection` con seleccion nueva) coloca el cursor al final y reabre el menu
de la palabra confirmada (`ConfirmedWordTap`). La franja es estatica, con 3 huecos fijos e iguales
(izquierda, centro, derecha): el centro lleva `chips[0]`, los chips de palabra
nueva prefieren la derecha y el resto la izquierda, con respaldo en el otro hueco
si esta ocupado y desbordes descartados (`SuggestionPolicy.placeInSlots`). `S` incluye los splits
exactos y, como fallback del core cuando no hay split exacto, un split tolerante a
1 errata (2 piezas, 1 edicion total, palabra 5..16 escalares, pieza aproximada >=3,
`auto=false`; `Holanque` -> `Hola que`, `holque`/`holsque` -> `hola que`). Una
correccion `C` de extension pura (`isPurePrefixExtension`) se descarta si hay un `P`
estrictamente mas largo que la extiende (`isShadowedExtension`): no se ofrece en
franja ni menu y no se autocorrige en frontera (`effectiveCorrection`), con
controles `transcripcione` -> `transcripciones` y `perrro` -> `perro`.
`+ Añadir «palabra»` convive con los chips del motor sin desplazarlos: ocupa el
hueco libre (hasta 3 en total), no se crea con 3 chips del motor ni sin motor
`READY`/pack activo, y ya no lo suprime un prefijo `P`. Ademas, el
diccionario de usuario y el aprendizaje local por pack activo
(`UserLexiconStore`, `LearningStore`, `LearningPolicy`,
`LearningBlocklistStore`, `UserDataManager`, `UserDataTransfer`) viven
en `filesDir/teclado_blood/user/<packId>/` y se gestionan desde Ajustes; la
promocion automatica a los 3 usos confirmados corre en un hilo de fondo FIFO
(`PromotionQueue`) para no bloquear el tecleo con `is_known` ni con disco; el motor
los consume mediante `is_known`/`user_add`/`user_clear`/`learn`/`learn_clear`/
`set_personalization` (ver `PACK_FORMAT.md`). Las trazas opt-in
(`bloodboard-traces-v2`, con `RESULT`/`HOST`/`STOP reason`, chips con `origin`
`pack`/`user`/`learned`/`unknown`, `word` en `BOUNDARY`/`COMMIT` y lectura
compatible de v1 y de trazas sin `origin`) y el diagnostico tecnico (cabecera con
contadores `user_lexicon_*` solo digitos) se exportan por SAF y se comparten con
`ShareExport`/`ShareExportProvider` (selector del sistema desde `cacheDir/share/`)
desde DIAGNOSTICO. Los packs se
descargan fuera de la
app (navegador/`gh`/`curl`), se validan por tamano y
SHA-256 contra el catalogo y se instalan atomicamente mediante el selector SAF;
el APK base no contiene diccionarios.

### Tema Blood y atribucion

El tema Blood (fondo oscuro, acentos rojos `#DC1F3A`, tipografia mono y
condensada) se inspira en los tokens visuales de [blood-lang.org](https://blood-lang.org),
proyecto de Anomaly bajo licencia MIT; BloodBoard no es oficial ni tiene
afiliacion. Las fuentes incluidas (OpenMono Kinky, OpenMono Cond y Anton) son OFL
1.1 y sus textos completos viajan en el APK. Existe tambien un tema Clasico y tres
formas de tecla compartidas (Gota, Cuadrado, Redondo). Cada tema puede
sobrescribir su color de acento y su color de letra desde **APARIENCIA**
(`border_color_blood`/`border_color_classic` y
`text_color_blood`/`text_color_classic`); el acento cambia bordes y rellenos
tintados (funcionales, capas, Enter, Shift, chip pulsado, fila seleccionada),
con auto-contraste de textos si no hay color de letra; sin overrides se usa la
paleta base y la tecla de moneda dorada y la linea de la franja de sugerencias no
cambian. La tecla de moneda (`sym_currency`) mantiene un estilo dorado propio en
ambos temas (`#FFD166` con texto `#0A0A0A` y borde `#FFF1C1`, pulsada `#E0A82E`),
distinto del rojo Blood.

### Como se construyo

El proyecto se desarrollo con OpenCode (agente de programacion con IA) siguiendo
un plan por hitos con verificacion independiente: cambios pequenos, tests JVM por
logica, gates de build (tests debug/release, R8, `aapt2`, `apksigner`,
`zipalign`), emulador Android API 36 para los flujos tactiles y limpieza de
temporales. El motor Blood se construyo con su toolchain y se valido con pruebas
propias de carga de packs, evaluacion y latencia host.

### Mediciones reales (2027-01-02; lib y tests del core del 2027-01-01)

- APK release 0.2.2-blood: **1378249 bytes** (objetivo <= 2 MB cumplido, 1.31 MiB,
  sin diccionarios dentro), 42 entradas en el zip, 1 dex (`classes.dex` 480272
  bytes, SHA-256
  `06c4b4798967cd04af5897091db76816b9b31d48ad25371a1c214603ed486db1`), firmada
  v2/v3 (`apksigner verify --min-sdk-version 26 --verbose` da v2 y v3 true),
  `zipalign -c -v 4` correcto en release y debug, 0 permisos (`aapt2 dump
  permissions` solo `package: primigenum.blood.keyboard`), `aapt2 dump badging`
  `versionCode='39' versionName='0.2.2-blood'`, minSdk 28, targetSdk 35, `ime`,
  `arm64-v8a`; sin packs, sin `DebugActivity` y sin `classes2.dex`; SHA-256
  `dc5a04c6ec3ef9a1560716425ac647beced311c4c7609b06dd5adf832b7f6694`, copia local
  `bloodboard-0.2.2-blood.apk` en la raiz del proyecto (en desarrollo, no
  publicado); `mapping.txt`: 3710717 bytes, SHA-256
  `5c4e1d3ab3190eb84b66f700815ff7d62a4f7dc33fb8cf26a51b160d17c03c28`; hashes de
  `libteclado_blood.so` `a73e91dd…` 472440 bytes, `libblood_jni.so` `5c163372…`
  13568 bytes y `catalog.json` `65733384…` 1848 bytes identicos a los del APK
  0.2.0 y a `AGENTS.md`. Cambio funcional: tras tocar un chip de prediccion, los
  signos de cierre `, . ? ! ; : … ) ] } » ” ’` quedan pegados a la palabra
  (`palabra.`); aperturas, comillas rectas, `-` y el resto conservan el espacio.
  Ademas la raiz de Ajustes anade la tarjeta **CAMPO DE PRUEBAS** (entre `EN USO`
  y TECLADO) con un campo de texto para probar el teclado y las sugerencias dentro
  de BloodBoard: `TYPE_CLASS_TEXT` sin `NO_SUGGESTIONS` (chips visibles), el texto
  se conserva entre recomposiciones de la pantalla y la ventana encoge con el IME
  (`adjustResize` + `WindowInsets.Type.ime()`).
  Para probar el teclado ahi: abre Ajustes (pulsacion larga en Intro ->
  Ajustes), toca el campo y teclea (`cas` muestra los chips en la franja; el
  texto sigue tras entrar en una pantalla hija y volver).
- APK debug 0.2.2-blood: 4972104 bytes, SHA-256
  `ce943a1cb723748858dbf2c056a740bfe2fafa2b421faadd99d625bb3b5a2016` (45 entradas,
  3 dex: `classes.dex` 2626000 bytes, `classes2.dex` 11884 bytes, `classes3.dex`
  1273432 bytes; `arm64-v8a` con `libteclado_blood.so` 472440 bytes `a73e91dd…` y
  stub x86_64 `libteclado_blood.so` 5160 bytes / `libblood_jni.so` 12624 bytes).
- APK release 0.2.1-blood: **1377993 bytes** (objetivo <= 2 MB cumplido, 1.31 MiB,
  sin diccionarios dentro), 42 entradas en el zip, 1 dex (`classes.dex` 477136
  bytes, SHA-256
  `2a56eaabaef669c9e28bc75f9f0a33ae7df9acff6effbf50b8c6c6d75006681f`), firmada
  v2/v3 (`apksigner verify --min-sdk-version 26 --verbose` da v2 y v3 true),
  `zipalign -c -v 4` correcto en release y debug, 0 permisos (`aapt2 dump
  permissions` solo `package: primigenum.blood.keyboard`), `aapt2 dump badging`
  `versionCode='38' versionName='0.2.1-blood'`, minSdk 28, targetSdk 35, `ime`,
  `arm64-v8a`; sin packs, sin `DebugActivity` y sin `classes2.dex`; SHA-256
  `af1b4bfd14e2905b873018716ef9945313e01bb88c55c29daee9762925334fcd`, copia local
  `bloodboard-0.2.1-blood.apk` en la raiz del proyecto (en desarrollo, no
  publicado); `mapping.txt`: 3703570 bytes, SHA-256
  `c23369bfd24cb443ed672a2b0766a4247258911220a0669e16283885144b8300`; hashes de
  `libteclado_blood.so` `a73e91dd…` 472440 bytes, `libblood_jni.so` `5c163372…`
  13568 bytes y `catalog.json` `65733384…` 1848 bytes identicos a los del APK
  0.2.0 y a `AGENTS.md`.
- APK debug 0.2.1-blood: 4971872 bytes, SHA-256
  `69c4743ddfda68079d76c5c7ca340a1b7bc066963edc3b2406d3e65dcccf380a` (45 entradas,
  3 dex: `classes.dex` 2626000 bytes, `classes2.dex` 11764 bytes, `classes3.dex`
  1266692 bytes; `arm64-v8a` con `libteclado_blood.so` 472440 bytes `a73e91dd…` y
  stub x86_64 `libteclado_blood.so` 5160 bytes / `libblood_jni.so` 12624 bytes).
- APK release 0.2.0-blood: **1327561 bytes** (objetivo <= 2 MB, sin diccionarios
  dentro), 42 entradas en el zip, 1 dex (`classes.dex` 428544 bytes, SHA-256
  `0268585ad1634d6734adf47a2c8b1fa53c338ca602665b233bb1d5cef9cf334f`), firmada
  v2/v3 (`apksigner verify --min-sdk-version 26 --verbose` da v2 y v3 true; con
  el minimo por defecto solo v3), `zipalign -c -v 4` correcto, 0 permisos,
  `classes.dex` sin `DebugActivity`; rebuild limpio reproducible byte a byte
  verificado historicamente solo para 0.1.33; SHA-256
  `3a2d278d6cff53f5feeabf1d0f12a64cafc3c43626c4d16722183e680dbf554d`, publicado
  como asset del release `v0.2.0` (los releases `v0.2.4` y `v0.2.0` y la APK
  `0.2.0-blood` ya estan publicados). `mapping.txt`:
  3284163 bytes, SHA-256
  `277c445c5bb78e97b173955da100f85197090b73a499f7ef49e22f8662964c91`.
- `libteclado_blood.so` arm64: **472440 bytes**
  (`a73e91ddd26da4bd64abbeeee3a995dfcd787947b042970e56980aa576e78c15`, motor Blood
  0.0.29: `next_words` con ranking suavizado/interpolado trigrama+bigrama+unigram y
  fallback unigrama determinista, calibracion de personalizacion, correccion
  contextual de palabras cortas, split de 1 errata, prefijos de usuario antes que
  el pack con promocion contextual acotada a `wlen >= 10` y `plen >= 2`, peso por
  recencia de palabras de usuario exentas de `exact_priority`, palabras de usuario
  en `next_words`/`predict_folded_ctx`, filas bigram aprendidas en `next_words`
  solo con contexto de una palabra (`prev` vacio) y tope
  `LEARNED_P_SHARE_PCT = 4` en `P`/`C` contextuales, origen del chip en el wire,
  palabras de usuario como candidatos `C`/`S` con origen `u`, `user_add` triestado
  1/0/-1 y optimizaciones de latencia sin cambio de salida; header
  `teclado_blood.h` 3444 B `6ac566d1…` y 19 simbolos ABI sin cambios);
  `libblood_jni.so` arm64: **13568 bytes**
  (`5c1633721edecb384d7914e82bbfe37c6bd1b667e58288d5d808bddba165fb75`, 14 funciones
  JNI); stub debug x86_64: `libteclado_blood.so` 5160 bytes
  (`19f7f14aa131e272115952a9ea77605394cfa035bdfa600a29bc8dab0d3fd155`) y
  `libblood_jni.so` 12624 bytes
  (`0ff4d5a13762811661db3b3fd263711287e4068d6b3eb6df0b472619b944964e`).
- Packs: ES 0.2.4 **723851 bytes**, EN 0.2.0 **778814 bytes**, RU 0.2.0 **716451
  bytes** (catalogo embebido `catalog.json` 1848 bytes, SHA-256
  `65733384a660c229ef0ed0649d739c1b2ac120a19ee939b4bb3dac3057ff91bc`); zips
  publicados en `v0.2.4` (ES) y `v0.2.0` (EN/RU); hashes de los zips `b51ddfe6…`,
  `afe1bb9e…`, `3e3a1c56…`; la evaluacion carga ES 25509 palabras / 134542
  n-gramas, EN 31383 / 129779 y RU 55361 / 78152.
- Tests JVM: **48 suites, 1209 tests por variante** en Debug y Release (0 fallos,
  0 errores, 0 omitidos; `--rerun`; desglose por suite en los XML de
  `app/build/test-results/testDebugUnitTest` y
  `app/build/test-results/testReleaseUnitTest`). Tests del core Blood: **91/91** (0 fallos; detalle en
  el repo del core), lint 0.
- Evaluacion del motor: **285/285** casos (ES **182/182** con `prefix` 20/20,
  `next_words` 18/18, `autocorrect` 24/24, `segment` 5/5, `suggest_ex` 71/71,
  `suggest_ex_ctx` 28/28 y `phrases` 16/16; EN 55, RU 48); 13 casos K21a del split
  de 1 errata, 15 casos K22a de correccion contextual corta y 16 de frases;
  revalidada con Blood 0.0.29 (arm64 con NDK r28c y host).
- Latencia host x86_64 (snapshot historico K21a, 2026-12-27, Blood 0.0.23, 20000
  peticiones, calentamiento 2000, ES 0.2.3; no re-medida para K25 ni para 0.2.0): split de 1
  errata `suggest_ex holanque` p95 **644.179 us** y `suggest_ex_ctx holanque
  prev1 hola` p95 **964.720 us**; peor p95 **4.431 ms** (`suggest_ex_ctx t` con
  `prev1=que`, `prev2=hola`, 4431.366 us) y referencias `suggest_ex holamundo`
  513.755 us y `suggest_ex porejemplo` 462.418 us; mediciones historicas
  2026-12-26 RU 2.323 ms y EN 1.563 ms no re-medidas; no medida en dispositivo
  arm64.
- APK debug (desarrollo/emulador): 4820916 bytes, SHA-256
  `8a9f9b69e0a788d29c81b1954b1e4eec0f9f80b621f19196a811c373d719d654` (45 entradas,
  3 dex: `classes.dex` 2626000 bytes, `classes2.dex` 9888 bytes, `classes3.dex`
  1126652 bytes; incluye `arm64-v8a` con `libteclado_blood.so` 472440 bytes
  `a73e91dd…` y stub x86_64).
- Limites: CJK y RTL fuera de alcance; sin medicion de latencia en movil arm64; el
  emulador x86_64 no ejecuta prediccion real (stub); el subrayado ondulado rojo
  solo esta garantizado en la franja del teclado (en el texto del host el subrayado
  rojo y el rojo persistente al confirmar son best-effort: `UnderlineSpan` +
  `ForegroundColorSpan` pueden ser ignorados por el host; el menu al tocar una
  palabra confirmada solo funciona si el host notifica el toque como seleccion
  nueva y el cursor se mueve al final de la palabra); el split de 1 errata puede
  proponer splits en palabras desconocidas, nombres propios o extranjeras (solo
  palabras desconocidas de 5..16 escalares, 2 piezas, `auto=false`); la correccion
  contextual corta solo actua con `prev1` no vacio sobre palabras desconocidas de
  2–3 escalares a 1 edicion, con margen 1.5 y `auto=false`, por lo que puede
  proponer un chip en nombres cortos, mientras las palabras conocidas no reciben
  `C`; `ha funciona`
  no se corrige a `ha funcionado` (`funciona` es palabra valida y el pack actual no
  trae ese n-grama); diccionario de
  usuario limitado a 2000 palabras (32 escalares / 128 bytes UTF-8); aprendizaje
  local en `blood-learning-v2` limitado a 4000 filas con contador <= 1 000 000
  (cota de fichero 1 656 018 bytes) y decaimiento de semi-vida 30 dias UTC (poda
  por peso efectivo), solo palabras de letras Unicode de 1 a 32 escalares,
  caducidad de 90 dias sin uso, lista negra de maximo 2000 palabras (FIFO),
  promociones automaticas en `learning_promotions.tsv` (`blood-promotion-v1`)
  limitadas a 4000 filas / 636 019 bytes, 3 confirmaciones, candidatas caducan
  tras 90 dias, contador <= 1 000 000, desalojo solo de auto-promocionadas por
  menor uso, ultimo uso mas antiguo y palabra (nunca manuales), y sin promocion
  si el diccionario esta lleno y no hay auto-promocionada desalojable;
  interruptor `learning_enabled` (default on; apagado no borra datos), undo
  conservador de chip (resta 4) y export/import limitados a
  4 MiB / 20 000 lineas; el motor core necesita la
  toolchain Blood (no publica; 0.0.29 es la version actual por defecto) para
  recompilarse, y regenerar los packs requiere los exports de Tatoeba (CC BY 2.0
  FR).
