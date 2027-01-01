# AGENTS.md — BloodBoard (app Android)

## Contexto

BloodBoard es un IME Android nativo (Kotlin/Java, sin AndroidX ni Compose) con
prediccion y autocorreccion multiidioma (ES/EN/RU). El motor vive en el repositorio
hermano `primigenum/bloodboard-core` (lenguaje Blood) y los diccionarios son packs
externos al APK. La app no tiene permiso `INTERNET` ni codigo de red; los packs se
descargan con el navegador y se importan por SAF con verificacion de tamano y
SHA-256 contra el catalogo embebido. El motor expone `suggest_ex` (correcciones,
splits y prefijos) y `suggest_ex_ctx` (fusion contextual con las dos palabras
previas, `prev1`/`prev2`); la app usa `suggest_ex_ctx` y envia `prev1`/`prev2` en
`SuggestionPolicy.ForWord` y en la clave de cache de `BloodEngine`
(`TextContextParser.LOOKBEHIND_CHARS = 100`, tres palabras maximas de 32 escalares
mas separadores, para dos palabras previas completas). El wire lleva
origen del chip: `suggest_ex`/`suggest_ex_ctx` emiten
`kind\ttext\tscore\tauto\torigin` y `next_words` `text\torigin` (`p` pack, `u`
usuario, `l` aprendido; `suggest_ex` nunca `l`); la app acepta el core viejo
(`suggest_ex` de 4 campos y `next_words` de 1) y cualquier codigo desconocido como
`ChipOrigin.UNKNOWN`. Por defecto
`Sugerencias` esta activo y la
autocorreccion automatica desactivada: los chips de correccion se muestran sin
cambiar el texto, espacio/signo/Enter dejan la palabra cruda y solo tocar un chip
la reemplaza; si se activa la autocorreccion, espacio/signo la aplican y Enter
nunca; sin `Sugerencias`/`noSuggestions` no hay sugerencias ni chips. La franja de
sugerencias es estatica y determinista: 3 huecos fijos e iguales, ordenados
izquierda, centro y derecha (`SuggestionStrip.SLOT_COUNT = 3`,
`slotRects`/`slotIndexAt`); `SuggestionPolicy.placeInSlots` pone en el centro
`chips[0]` (la sugerencia mas probable, aunque sea `+ Añadir`/palabra nueva si es
el unico o el primero) y lo resalta si es una recomendacion del motor
(`isTopOneRecommendation`: solo el indice 1 con `CORRECTION`/`SPLIT`/`PREFIX`/
`NEXT_WORD`; `ADD_WORD`, palabra desconocida, hueco vacio y laterales no):
`SuggestionStripHighlight.topOne` usa texto y contorno en `stripPressedFill` si su
contraste WCAG sobre `stripBackground` es >= 4.5 (`MIN_TEXT_CONTRAST`), si no
`stripText`, siempre en negrita (Blood `#F23652` sobre `#0C0C0C` = 5.053:1).
Para el resto en orden, los de palabra nueva (`NEXT_WORD`/`ADD_WORD`) prefieren
la derecha con respaldo a la izquierda si esta ocupada, y los demas
(`CORRECTION`/`SPLIT`/`PREFIX`) prefieren la izquierda con respaldo a la derecha
si esta ocupada; se descartan los desbordes (>3). Los lados conservan el orden del
motor dentro de cada tipo (`C > S > P`, nunca se reordena por score crudo) y
`SuggestionPolicy.filterConfident` descarta por tipo los candidatos por debajo del
10% del top de su propio tipo (`MIN_RELATIVE_CONFIDENCE_NUMERATOR = 1`,
`MIN_RELATIVE_CONFIDENCE_DENOMINATOR = 10`, umbral entero `ceil(top/10)` sin
overflow; no filtra listas de 1 ni tops <= 0, nunca descarta el top; se aplica a
correcciones tras `isAllowedCorrection`, splits y prefijos sin el eco
`it.text != request.word`, que tampoco eleva el top de `P`). No se mezclan modos:
`sanitizeStripChips` descarta `NEXT_WORD` cuando hay chips de palabra y se aplica
en `buildChips` y `placeInSlots`. Tocar un hueco vacio no hace nada y tocar un chip
visible aplica su accion. El teclado de
simbolos tiene 2 paginas: pag. 1 (`?123`) con digitos, `@ # & - _ + ( ) / <moneda>`,
`=\< * " ' : ; ! ? Borrar` y fila inferior;
pag. 2 (`=\<`) con `% [ ] { } < > = \`, ``~ ` | ^ ° •``,
`123 ÷ × √ π ¿ ¡ Borrar` y fila inferior; alternados `?→¿` y `!→¡` en pulsacion
larga, y al volver a letras se reinicia a la pag. 1. Limitacion conocida:
`ha funciona` no se corrige a `ha funcionado` (`funciona` es palabra valida y el
pack no trae ese n-grama).

Palabra desconocida con subrayado y menu (`SuggestionPolicy.buildWordMenu`,
`stripSlots`, `WordMenuInteraction`, `EditorSession.isCurrentMenuItem`/
`tapWordMenuItem`, `TecladoBloodService.showStrip`/`onWordMenuItemSelected`): cuando
la palabra en composicion es desconocida y accionable (`buildWordMenu`: peticion
`ForWord` con `wantCorrections`, completa sin excepcion, el motor no la conoce,
2..32 escalares, `isValidWord`, gating de sugerencias/personalizacion y
`allowAddWord`, y `WordSession.onResult` exige `request.word == composition`; nunca
en password/restringidos), la franja coloca un chip de palabra desconocida con subrayado rojo ondulado en
el hueco izquierdo, hasta 2 chips rapidos del motor (textos deduplicados) y, si
queda hueco libre tras ellos (0-1 chips del motor), el chip `+ Añadir «palabra»`
(`ADD_WORD`); sin palabra desconocida `stripSlots` replica `placeInSlots`. El chip
de palabra desconocida lleva el marcador textual `Nueva` delante de la palabra
(`UnknownWordChipLayout.MARKER = "Nueva"`, 5 code points; `UnknownWordChipLayout`/
`WordTextFit`, el marcador nunca se trunca y la palabra se ajusta al ancho
restante), asi que el literal y la accion de anadir son visibles y textuales sin
depender de color ni subrayado del host; el subrayado rojo ondulado garantizado
solo se dibuja en la franja. El chip senala que se puede tocar para abrir el
menu: es la unica via a «Añadir «palabra» al diccionario» cuando la franja esta
llena (chip de palabra desconocida + 2 chips C/S/P, sin hueco para `ADD_WORD`),
sin cambiar el orden C>S>P, `MAX_SUGGESTIONS` ni desplazar C/S; el indicador
aparece siempre que existe el chip de palabra desconocida (mismo gating que el
menu) y nunca sin el. Tocar el chip abre un menu modal
dibujado en la ventana del teclado (sin cambiar `stripHeight`, `desiredHeight` ni
las teclas) con titulo subrayado, todos los candidatos `C`/`S`/`P` sin duplicar en
orden del motor, la fila «Añadir «palabra» al diccionario» (mismo gating de
`ADD_WORD`, sin exigir hueco libre) y «Desistir»; se cierra al tocar fuera, soltar
Desistir, aplicar una accion o cambiar el estado de la franja. Aplicar un candidato
del menu usa la misma validacion y commit que el chip equivalente (`ChipCommit`,
`commitTextAtCursor`/`adjustCommitText`, mismo tratamiento de composicion
verificada o perdida) y rechaza menus obsoletos, seleccion o mitad de palabra;
añadir reutiliza el flujo de `ADD_WORD` (`UserLexiconStore`,
`LearningPromotionStore.removeWord`, `userAdd` e `invalidateRequestCache`). Tras un
alta aceptada (`ADDED`) y con el alta aun permitida, la franja muestra un aviso
transitorio `Añadida «palabra» · Deshacer` (`AddWordNotice`/`AddWordNoticeLogic`:
`DURATION_MS = 3000`, `noticeForOutcome` solo con `allowAdd` y `ADDED`,
`consumeUndo`/`clearOnTransition`, `AddWordNoticeLayout` ajusta confirmacion y
boton con `WordTextFit`); cualquier transicion o un aviso posterior lo retira (un
temporizador sustituido solo limpia su propio aviso) y tocar Deshacer deshace el
alta (`TecladoBloodService.onAddWordNoticeUndo`/`undoAddedWord`: quita la palabra
de `UserLexiconStore` y `LearningPromotionStore`, invalida lexico y reaplica
personalizacion, y devuelve la palabra a desconocida). Toda
transicion (letra, borrado, frontera, seleccion, chip, campo, pack o ajustes) limpia
la palabra desconocida y el menu; las marcas rojas de palabras ya confirmadas se
rigen por la memoria de `markedUnknownWords` (ver abajo). Subrayado best-effort en el
texto del host
(`EditorSession.compositionStyler`/`composingText`/`syncUnderlinedComposition`,
`TecladoBloodService.styleComposingText`): `Editor.setComposingText(CharSequence)`
envia `SpannableStringBuilder` con `UnderlineSpan` estandar y `ForegroundColorSpan`
con el color de peligro del tema activo (`wordUnderline`, Blood `#FF4057`), ambos
`SPAN_EXCLUSIVE_EXCLUSIVE`, solo mientras la composicion actual coincide con
`word.unknownWord` permitida (mismo gating; nunca en password/restringidos/
`noSuggestions`/`noPersonalizedLearning`/sugerencias desactivadas), `String` plano en
el resto y fallback a texto plano si crear los spans lanza `RuntimeException`; la
presentacion se concilia tras cada resultado del motor (solo se reenvia cuando cambia
respecto a lo ya presentado al host: subrayado rojo si la palabra desconocida
coincide, plano si desaparece la marca con composicion viva), con
`hostCompositionVerified` previo (cursor colapsado al final, region reportada por el
host igual o desconocida y `textBeforeCursor(composed.length) == composed`) para no
reescribir una region del host mas ancha o desplazada, actualizando
`selStart`/`selEnd`/`compositionCursor` al enviar; al desaparecer la marca con
composicion viva se restaura plano sin enviar `setComposingText("")`, y un
`setComposingText` que devuelve `false` no marca la presentacion y se reintenta en
el siguiente resultado. Limitacion Android: el subrayado ondulado garantizado solo
se dibuja en la franja del teclado; desde un IME no hay API para pintar ondulado rojo
en el texto de otra app, el host puede ignorar los spans (o pintar su propio
subrayado recto) y el color rojo del texto en el host es best-effort; el rojo
persistente al confirmar y el menu al tocar son best-effort (ver abajo). Las trazas
`bloodboard-traces-v2`: aplicar una fila del menu emite `CHIP` o
`ADD_WORD` con `slot` omitido y el hueco de palabra desconocida cuenta como
`UNKNOWN` en `strip_kind` (no es chip en `chips`) con `unknown_word=true` en el
estado.

Rojo persistente al confirmar y menu al tocar (`EditorSession.commitBoundary`/
`onEnter`/`enterCommitText`/`confirmEnterCommit`, `maybeHandleConfirmedWordTap`/
`handleConfirmedResult`/`requestConfirmedWord`, `rewriteConfirmedWordPlain`,
`ConfirmedWordTap`, `TecladoBloodService.showStrip`/`onWordMenuItemSelected`): al
confirmar en frontera o con Enter una palabra desconocida accionable sin correccion,
`commitBoundary` envia `composingText(committed, true, markedWord.length)` (spans
solo sobre la palabra, frontera plana) y `onEnter`/`enterCommitText` la envian con
los mismos spans; tras el commit correcto la palabra queda en la memoria de la
sesion `markedUnknownWords` (`MARKED_UNKNOWN_WORD_LIMIT = 64`, FIFO; sin
persistencia) y el host conserva el rojo si preserva spans en `commitText`. La
memoria se limpia en `resetField`, `suggestionsEnabled = false`, cambio de campo,
ajustes/privacidad y al cubrir la palabra con una seleccion
(`forgetSelectedMarkedWord`); `resetComposition`/`cancelPending`/`clearChips`/
`invalidateRequestCache` conservan la marca. Un backspace sobre la palabra marcada
readopta el prefijo como composicion (`handleMarkedWordBackspace`, con fallback a
borrado normal) y `forgetMarkedWordsTouchedByDelete` retira las marcas que el
borrado cubre. Tocar una palabra marcada llega solo por `onUpdateSelection`
(sin composicion, caret colapsado y `confirmedTapAllowed`: sugerencias activas y
sin `noSuggestions`/`noPersonalizedLearning`/password/restringidos):
`maybeHandleConfirmedWordTap` lee `ConfirmedWordTap.LOOKBEHIND_CHARS` antes y
`afterReadLimit` despues (solo si el sufijo antes del caret coincide con una palabra
marcada), si el toque cae dentro mueve el cursor al final con `setSelection` y pide
`ForWord` con `wantCorrections` (`requestConfirmedWord`). `handleConfirmedResult`
valida token, palabra, caret y frontera; un resultado desconocido con menu no vacio
fija `confirmedWord`, `word.setConfirmedUnknownWord` y `menuOpenRequested` (flag de
un solo uso que `showStrip` consume tras `setSuggestionStrip` para abrir el menu);
un resultado conocido o menu vacio retira la marca sin abrir; un resultado stale se
descarta con `RESULT stale`. `isCurrentMenuItem` acepta filas de la palabra
confirmada marcada; `tapWordMenuItem` rechaza `ADD_WORD`/`DISMISS` en la sesion (el
servicio atiende `Anadir` con `addWordToDictionary` + `rewriteConfirmedWordPlain`,
que reescribe la palabra en plano, y `Desistir` solo cierra el menu); un candidato
`C`/`S`/`P` reemplaza la palabra confirmada en texto plano (`applyChip` `Replace`
verificado) y olvida la marca; `Desistir` conserva texto y rojo. Limitaciones: el
host debe conservar spans en `commitText(CharSequence)` (si los descarta no hay
rojo); el toque solo llega via `onUpdateSelection` con una seleccion nueva distinta
de la actual (un host que no notifica toques o un toque en la posicion exacta del
caret actual no abre el menu) y al tocar dentro de la palabra el cursor se mueve al
final; los spans Android reales, el cableado del servicio y las notificaciones de
toque reales no se cubren con tests JVM.

Correccion contextual de palabras cortas: `suggest_ex_ctx` devuelve chips `C` para
palabras desconocidas de 2-3 escalares a 1 edicion de una palabra del lexico
cuando hay `prev1` (bigrama) o `prev2`+`prev1` (trigramas), rankeadas por peso de
contexto y frecuencia del lexico, con margen 1.5 sobre el segundo candidato (si no,
nada); `auto=false` siempre, asi que solo cambian el texto al tocar el chip.
Ejemplos: `Hola que tsl` -> `tal` (`Tsl` -> `Tal`), `qe` tras `por` -> `que`, `mu`
tras `es` -> `muy`, `boy` tras `me` -> `voy`; la excepcion real es `boy` tras
`yo`: `C=[soy, voy]` porque el corpus pesa `yo soy` (414) mas que `yo voy` (62).
Sin contexto (`tsl` suelto o `tsl zzz`) no hay `C`; las palabras conocidas no
reciben `C`; `suggest_ex` legacy no cambia. La app pide correcciones desde 2
escalares (`SuggestionPolicy.MIN_CORRECTION_SCALARS = 2`) y
`shouldApplyCorrection` conserva `MIN_AUTOCORRECT_LENGTH = 4`, asi que una palabra
corta muestra chip pero nunca se autocorrige en frontera. `Hola que tsl` con el
motor devuelve chips `tal` (centro) + `+ Añadir «tsl»` (derecha) si el motor no
conoce `tsl` y queda hueco; tocar `tal` deja `Hola que tal ` con el cursor al
final.

`C` de extension pura (`SuggestionPolicy.isPurePrefixExtension`: `candidate.length >
word.length && candidate.startsWith(word, ignoreCase = true)`, sin edicion interna)
queda desplazada si existe al menos un `P` estrictamente mas largo que esa
correccion (`isShadowedExtension`: `p.length > candidate.length &&
p.startsWith(word, ignoreCase = true)`): `isAllowedCorrection` la excluye, asi que no
se ofrece como chip `C` ni en la franja ni en el menu modal y `effectiveCorrection`
no la cachea como autocorreccion de frontera; los `P` largos ocupan los huecos. Sin
un `P` mas largo se mantiene el comportamiento (`transcripcione` ->
`transcripciones`); las correcciones con edicion interna (`perrro` -> `perro`)
siguen mostrandose y autocorrigiendose.

`S` incluye los splits exactos y el fallback tolerante a 1 errata del core, que
solo corre si la pasada exacta no da split: 2 piezas, 1 edicion total (insercion,
borrado, sustitucion o transposicion adyacente) en una pieza y la otra exacta;
palabra de 5..16 escalares, pieza aproximada >=3 y longitudes 2..16,
`SPLIT_EDIT_PENALTY=8.0`, mismas reglas de frecuencia/bigrama/coste (tope 45,
margen 2), superficies del lexicon y patron de mayusculas, `auto=false` y nunca
devuelve la palabra tecleada; conocidas, `Mixed`, digitos, simbolos y splits
exactos no pasan. Ejemplos: `Holanque`->`Hola que`, `holanque`->`hola que`,
`HOLANQUE`->`HOLA QUE`, `holque`/`holsque`/`holaquw`/`holaqeu`->`hola que`;
negativos `holaqu`, `holaq`, `HolaNque`, `holanque1`. El split nunca autocorrige:
solo cambia el texto al tocar el chip `S`.

Next-word bajo demanda (`SuggestionPolicy.plan`, `WordSession`, `EditorSession`):
`ForNextWord(prev, current)` solo se pide sin composicion ni palabra en curso y con
`lastWord` en frontera, sugerencias activas, `!flags.noSuggestions` y
`flags.editable` (`EditorFlags.editable` = `(inputType and TYPE_MASK_CLASS) != 0`; `TYPE_NULL`
o clase 0 no es editable y no recibe sugerencias ni peticiones; `fromImeOptions`
usa `TYPE_CLASS_TEXT`); en cualquier otro caso la peticion es `None`. Cada peticion
estrena token de generacion (`WordSession.currentToken`): un callback con
`token != currentToken` no pinta chips ni refresca la franja (en traza queda como
`stale` si su peticion pendiente sobrevivio). `WordSession` retiene la ultima
franja no vacia por clave exacta `ForNextWord(prev, current)` en
`retainedNextWord`: un resultado `complete` vacio del mismo contexto conserva los
chips previos y `complete=false` los limpia; se descarta en cualquier transicion
de letra, borrado, frontera, campo, seleccion, ajustes o pack
(`clearNextWordRetention`, tambien en `invalidateRequestCache`) y en `requestFor`
cuando el nuevo request no coincide; los setters `autocorrectEnabled` y
`suggestionsEnabled` tambien limpian la retencion. Los modos no se mezclan:
`sanitizeStripChips` descarta `NEXT_WORD` si hay chips de correccion/split/prefijo
(ver arriba).

Cursor, seleccion y edicion segura (`EditorSession.kt`, logica pura sobre las
interfaces `Editor` y `SuggestionEngine`, cubierta en `EditorSessionTest.kt` y
`SentenceTypingTest.kt`): una seleccion limpia chips y composicion y un tap de chip
obsoleto no muta texto; `Replace` valida la palabra anterior real y no reemplaza
con seleccion, `selectedText() == null` ni a mitad de palabra; el movimiento de
cursor/DPAD sincroniza la seleccion real, suprime chips a mitad de palabra, evita
doble espacio antes de espacio/puntuacion, no sustituye palabras de mas de 32
escalares, tolera reentrada de callbacks y `deleteSurroundingText=false`,
deduplica peticiones por posicion (ocurrencias identicas) y sincroniza la
composicion con `expectedCursor`; un resultado tardio tras cambiar la seleccion se
descarta. `onUpdateSelection` tolera callbacks atrasados, offsets obsoletos o regiones
`candidates` mas anchas: si la comprobacion estricta falla,
`CompositionSync.reconcileSelection` conserva la composicion solo cuando
`textBeforeCursor(composition.length) == composition` y la seleccion real del host esta
colapsada al final o dentro de la composicion (sin seleccion del host manda el
texto si el callback llega colapsado; un rango en el callback resetea);
solo resetea cuando el texto real o la posicion indican cambio real (rango, cursor
fuera de la palabra, texto distinto) y emite `HOST reset_composition` al cerrar una
region residual del host.

Chip `PREFIX` y composicion verificada (`SuggestionPolicy.buildWordChips`,
`SuggestionPolicy.ChipCommit.decide`, `EditorSession.tapChip`,
`TecladoBloodService`): `buildWordChips` nunca emite un chip `PREFIX` igual a la
palabra tecleada (el motor puede repetir la palabra exacta en `P`; se descarta
siempre, igual que en `buildWordMenu`). Con composicion activa verificada el chip
decide `Insert` (tambien `PREFIX`) como en 0.1.29, salvo un `PREFIX` igual a la
palabra tecleada (`chip.text == request.word`), que decide `Ignore` sin borrar ni
escribir; el resto de predicciones `PREFIX` (incluidas tildes o erratas que no
extienden estrictamente la palabra) siguen insertando, y `NEXT_WORD` sin
composicion sigue con `Insert`. Un `PREFIX` sin composicion activa sobre una
palabra confirmada (`ForWord` no `None`, `cursorAtWordEnd`,
`previousTextMatches != false`, extension del chip case-insensitive mas larga que la
palabra y `codePointCount <= 32` escalares) decide `Replace` (borra la palabra y
escribe el chip con `commitTextAtCursor`) o `Ignore`, nunca `Insert`; el resto de
casos sin composicion activa se ignoran. El chip `PREFIX` identico a la palabra
escrita que reinsertaba la misma palabra mas un espacio al pulsarlo con composicion
activa queda corregido en 0.1.30-blood. Antes de aplicar un chip la composicion
local solo cuenta si
`editor.textBeforeCursor(composition.length) == composition`; si no coincide se
limpia (`resetComposition` + `finishComposingText` + resync) y el chip se decide como
sobre palabra confirmada. Con decision `Replace`/`Insert` el chip se aplica de forma
verificada: primero cierra la composicion del host (`finishComposingText`; si falla o
el texto antes del cursor no se puede leer, no se escribe y se conserva la proteccion
`hostCompositionUncertain` hasta un callback autoritativo o hasta que una escritura
posterior acote la region con `setComposingRegion` aceptado), luego borra con
`deleteSurroundingText` solo si el texto real termina en la palabra/composicion,
comprueba cuanto borro el host (`extractedSelection` o inferencia por el prefijo del
texto capturado) y restaura lo perdido si borro de menos o de mas; al commitear
verifica que el texto real antes del cursor es el prefijo esperado mas el chip y, si
el host conservo una region mas ancha y sustituyo texto previo, retira lo insertado y
restaura la ventana capturada antes de abortar. Si `commitText` falla, `Replace`
restaura la palabra original e `Insert` la composicion borrada; un chip ignorado emite
`HOST chip_apply` con `decision: Ignore` y `delete_count: 0`. Con composicion local
vacia `tapChip` cierra una composicion residual del host con `finishComposingText`
antes de `Replace`/`Insert`, `commitBoundary` la cierra tras un `commitText` correcto
y `onUpdateSelection` con region `candidates` no vacia la cierra. `deleteBackward`
no es optimista: si `setComposingText(remaining)` devuelve `false` no avanza
composicion ni cursor, resincroniza y, si el texto real ya no contiene la composicion
local, la limpia con `resetComposition` + `finishComposingText`. `commitLetter` con
composicion vacia y sin seleccion al final de una palabra real (`textAfterCursor(1)`
no continua la palabra, sin surrogados partidos y <= 32 escalares) readopta la palabra
completa con `setComposingRegion(cursor - word.length, cursor)` +
`WordSession.readopt(word, letter)` + `setComposingText(palabra + letra)` para que el
motor reciba `ForWord` de la palabra completa; si el host no soporta
`setComposingRegion` (devuelve `false`) cae al comportamiento anterior (composicion
solo con la letra); si devuelve `true` pero ignora la region y duplica la insercion,
la retira y vuelve al camino de solo la letra cuando puede cerrar y limpiar (si no,
no escribe mas), y si `setComposingText` falla tras marcar region cierra con
`finishComposingText`, limpia la composicion local y recalcula sugerencias sobre el
texto confirmado. `FieldStartTracker` evita resetear composicion/estado en
`beginField` cuando `onStartInput`/`onStartInputView` llegan con `restarting=true` y
la misma conexion activa; `endField` lo limpia. Las escrituras directas del servicio
(`noSuggestions` o sugerencias apagadas) pasan por `prepareHostForDirectWrite` y se
omiten si el host no queda en un estado seguro.

Coste de lecturas y seleccion acotada (`EditorSession`, `TecladoBloodService`):
`extractedSelection` pide `ExtractedTextRequest` acotado (`flags = 0`,
`EXTRACTED_TEXT_HINT_MAX_CHARS = 4096`, `EXTRACTED_TEXT_HINT_MAX_LINES = 1`) y solo
consume los offsets (`extractedSelectionOffsets`: `startOffset + selectionStart/End`;
si el host ignora los hints, los offsets siguen siendo correctos); nunca hace
lecturas de 1 M ni usa el texto extraido. Las lecturas de contexto se acotan a
`HOST_TEXT_LIMIT = 4096`; con `ExtractedText` nulo la seleccion cae a `-1..-1`
(sin seleccion conocida) y en campos largos los chips se verifican por sufijo
acotado; con ventana truncada sin caret real no se restaura a ciegas y se aborta.
Cada accion reutiliza una unica pareja de lecturas `textBeforeCursor`/
`textAfterCursor` cacheada por seleccion (invalidada en escrituras; reutilizada
en la accion siguiente confirmada) que alimenta a la vez el snapshot de traza, la
composicion y la peticion; con trazas activas no se hace ningun IPC extra respecto
a trazas apagadas (el snapshot de texto se deriva de las lecturas ya hechas).
`onUpdateSelection` tiene fast path sin lecturas ni peticiones cuando el callback es
el ack de la ultima escritura propia o un duplicado del estado actual (evita
auto-mayuscula y trabajo derivado en cada ack).

La tecla de moneda es una sola tecla al final de la fila 1 de la pag. 1 (id
`sym_currency`, indice 9): su etiqueta y lo que inserta al pulsarla es la moneda
predeterminada (`€` EUR por defecto, `$` USD, `£` GBP, `¥` JPY). Se pinta como
tecla dorada propia en ambos temas (`CURRENCY_FILL #FFD166`, borde `#FFF1C1`,
texto `#0A0A0A`, pulsada `#E0A82E`; `BloodTheme.CURRENCY_*` y
`KeyboardPalette.currency*`, fondo solido sin gradiente Blood, override Classic ni
revelado rojo). Al mantenerla pulsada abre un popup con la activa primero y el
resto de monedas en orden `Currency.entries` (`KeyboardModel.currencyKey`), y
soltar una alternativa la inserta sin
cambiar la predeterminada; soltar sin deslizar inserta la predeterminada; el popup
cabe en 320dp aun con la tecla en el borde derecho. La pag. 2 ya no tiene `$`, `£`
ni `¥`.
`Currency` (`symbol`, `storageValue`) y su valor por defecto viven en
`KeyboardSettings`; un valor ausente o desconocido cae a `€`. En Ajustes ->
TECLADO (autocorreccion, sugerencias, tecla de idioma y moneda, en ese orden), al
final de la tarjeta hay una fila «Moneda» con el valor actual y chevron que abre un
dialogo tematizado de opcion unica con las 4 monedas (`settings_currency_*`)
que persiste en `bloodboard_settings` (clave `currency`, valores
`eur`/`usd`/`gbp`/`jpy`) y actualiza el teclado en vivo sin recrear la Activity; los
controles se deshabilitan mientras hay operaciones o cambio de tema. Tema, color de
acento, color de la letra y forma de teclas viven en la seccion APARIENCIA (ver
abajo).

Multi-diccionario instalado (`PackSelection`, `SettingsPackRows`,
`InstalledKnownWords`). `KeyboardSettings` anade `enabledPackIds` (clave
`enabled_packs`, CSV como `es,en` en `bloodboard_settings`) y conserva `activePack`
(`active_pack`); `KeyboardPreferences` serializa/parsea el CSV. `PackSelection`
(logica pura) mantiene los invariantes: los habilitados son subconjunto de los
instalados, el activo siempre esta efectivamente habilitado y con algun pack
instalado nunca quedan cero habilitados. Sin `enabled_packs` explicito (instalacion
previa) se habilita solo el activo resuelto (`effectiveEnabled`); `resolveActive`
elige el activo pedido si esta habilitado, si no el primer habilitado, si no el
pedido si esta instalado, si no el pack ES por defecto
(`PackStore.DEFAULT_PACK_ID`) y si no el primero instalado. `order` pone primero los
del catalogo y luego los ids desconocidos por orden alfabetico. Importar un pack lo
habilita y conserva el activo previo (solo pasa a activo si no habia activo
valido); habilitar materializa el conjunto efectivo; deshabilitar el ultimo
habilitado se rechaza (`settings_pack_last_enabled`) y en la fila su interruptor
queda deshabilitado; deshabilitar el activo mueve el activo al siguiente
habilitado en orden de catalogo con vuelta; borrar el activo mueve al primer
habilitado en orden de catalogo; borrar el ultimo habilitado deja
habilitado el primero instalado. Solo el pack activo carga motor, predicciones,
sugerencias, `next_words`, aprendizaje y personalizacion
(`filesDir/teclado_blood/user/<packId>/`). `InstalledKnownWords` es un indice puro
sobre `rules.json` y `lexicon.txt` de todos los packs instalados (tolera packs
corruptos por separado) que reproduce el predicado `is_known` del core; el servicio
lo prepara en `blood-start` junto al pack y lo reconstruye solo cuando cambia
`installedPacksDigest` (id, version, tamano y mtime del manifiesto de cada pack en
orden de catalogo), aunque el pack activo no cambie. `BloodEngine.setExtraKnownWords`
lo aplica a las peticiones y a `isKnown` (limpia la cache): una palabra conocida
solo por otro pack cuenta como conocida (`known=true`, sin correcciones ni splits) y
`BloodEngine.isKnown` la da por conocida, asi que el rojo de palabra desconocida, su
menu, `+ Añadir`, la promocion y la consulta de conocidas miran todos los packs
instalados, no solo el activo; si los packs instalados cambian sin cambiar el
activo, el servicio reemplaza el indice en sitio sin reiniciar motor ni pack. La
pulsacion larga del espacio (`BloodKeyboardView.onSpaceLongPress`, umbral
`SPACE_LONG_PRESS_MS`; `KeyboardModel.longPressAction` mapea espacio y
`SWITCH_LANGUAGE` a `LongPressAction.SWITCH_IME`) llega a
`TecladoBloodService.onSpaceLongPress` -> `spaceLongPress(enabledCount,
hasOtherIme)` y, con mas de un pack habilitado, abre el selector modal
`SpacePicker` dibujado en el head-room de la ventana del IME (patron de
`WordMenu`, sin `Dialog`): una fila por habilitado en orden de catalogo con su
nombre visible y marca en el activo (`PackSelection.resolveActive`), mas la fila
`Cambiar de teclado` (`space_picker_switch_ime`) solo con otro IME habilitado
(`hasOtherIme` = `InputMethodManager.enabledInputMethodList.size > 1`; sin el,
`SpaceLongPress.PACK_PICKER`). Tocar un pack cierra el selector y, si no era el
activo, lo activa por el mismo camino que `onSwitchLanguage` (persiste
`activePack`, recarga motor y layout); tocar `Cambiar de teclado` cierra y llama
`showInputMethodPicker()`; tocar fuera o cancelacion de gesto cierra sin cambiar
nada ni insertar espacio, y el long-press no inserta espacio al disparar ni al
soltar; la tecla atras la maneja el sistema (oculta el teclado, con el selector
abierto incluido) y tampoco cambia idioma ni texto. Con
<=1 habilitado y otro IME (`SpaceLongPress.IME_PICKER`) llama
`showInputMethodPicker()` directo; sin otro IME (`SpaceLongPress.NONE`) no hace
nada. La tecla de idioma visible (`languageKey`) al pulsar sigue cambiando al
siguiente habilitado (`onSwitchLanguage`); su pulsacion larga
(`onLanguageKeyLongPress` -> `languageKeyLongPress(hasOtherIme)`) abre el selector
de IME si hay otro IME y es no-op si no, y al soltar no ejecuta el tap. El
selector es logica pura (`SpacePicker`/`SpacePickerGeometry`/`SpacePickerInteraction`)
y al abrir o cerrar avisa `onModalOverlayVisibilityChanged` para recalcular los
insets (`modalOverlayOpen`). `refreshSettings` reacciona a cambios de `activePack`
o `enabledPackIds` y `refreshPackIfChanged` re-prepara el pack.

Ajustes usa el diseno «Panel Blood C» (`BloodSettingsActivity` con vistas de
plataforma, sin layouts XML ni recursos `-night`; tokens de color en
`SettingsTokens` para Blood y Clasico con sus pares de contraste WCAG, e
iconos/segmentos/fondo en `SettingsPanelViews`). La pantalla raiz tiene barra
superior `AJUSTES` (`settings_heading`) con el boton de icono compartir, hero `EN
USO` con el nombre del pack activo, codigo de dos letras
(`SettingsPackRows.codeFor`) y `%d diccionario(s) · Tema <Tema>`
(`SettingsPackRows.hero`/`meta`), y las secciones TECLADO, DICCIONARIOS,
APARIENCIA, APRENDIZAJE Y PALABRAS y SISTEMA en ese orden, con vista de estado y
pie `BLOODBOARD · PRIMIGENUM` (`settings_footer`). Las pantallas hijas viven en la
misma Activity con cabecera de volver (`settings_back`): detalle de diccionario
(`SettingsScreen.PackDetail`: cabecera con estado, filas Id/Version/Tamano/Licencia/
Origen/Atribucion/Estado, interruptor Habilitar, «Usar ahora» si procede, Abrir web,
Pagina y Borrar diccionario con confirmacion), Mi diccionario (`Lexicon`), Palabras
aprendidas (`LearningWords`), Diagnostico y trazas (`Diagnostics`) y Creditos y
licencias (`Credits`: version, atribucion, privacidad y boton Licencias). TECLADO:
interruptores Aplicar correccion automatica, Sugerencias y Tecla de idioma, y fila
Moneda con dialogo de opcion unica. DICCIONARIOS: filas de packs instalados en
orden de catalogo con insignia de dos letras, estado En uso/Habilitado/Deshabilitado
(`SettingsPackStatus`), interruptor (`settings_pack_switch`; deshabilitado si es el
ultimo habilitado), boton «Usar ahora» en habilitados no activos, chevron al
detalle, boton Importar diccionario (`settings_import_dictionary`, SAF 4101) y nota
`settings_dictionary_note` («La pulsación larga del espacio elige diccionario (o
cambia de teclado si hay otro método de entrada habilitado). El rojo de palabra
desconocida consulta todos los instalados.»); sin packs instalados muestra
`settings_no_pack`.
APARIENCIA: Tema (Blood | Clasico, segmento), Forma de teclas (Gota | Cuadrado |
Redondo, segmento compartido) y filas Color de acento y Color de la letra (muestra,
hex o «Por defecto», chevron; abren su dialogo de rueda). APRENDIZAJE Y PALABRAS:
fila Mi diccionario con recuento de palabras propias (`settings_lexicon_count_*`),
fila Aprendizaje local con recuento (`settings_learning_count_*`; sin pack activo
`Sin diccionario activo`) e interruptor «Aprender de como escribes»
(`learning_enabled`), y fila Palabras aprendidas; Mi diccionario y Palabras
aprendidas abren su pantalla hija y Aprendizaje local es fila con recuento e
interruptor.
SISTEMA: filas Diagnostico y trazas y Creditos y licencias. `SettingsPackRows`
tambien resuelve «Usar ahora» (`afterUseNow`: promueve un habilitado a activo y
materializa el conjunto efectivo) y los textos singular/plural (`meta`, `counter`).

Diccionario de usuario y aprendizaje local por pack activo. Con `Sugerencias`
activo, sin `noSuggestions`/`noPersonalizedLearning`, motor `READY` y pack activo,
al escribir un token valido de >=2 escalares que el motor no conoce la franja
anade al final `+ Añadir «palabra»` solo si queda hueco (0-2 chips del motor, hasta
3): los chips del motor (`C` > `S` > `P`, split con hueco reservado) nunca se
desplazan, 3 chips del motor no dejan hueco para `+ Añadir`, un prefijo `P` ya no
lo suprime y `Hola que` + `+ Añadir «Holanque»` pueden verse a la vez (split
al centro, ADD a la derecha). Sin pack activo no se crea `+ Añadir` (sin chip
muerto y se muestra el aviso `NO_DICTIONARY`); con pack activo y motor no `READY`
tampoco hay chips ni aviso (franja vacia). Tocarlo solo anade la
palabra al diccionario de usuario (no muta texto, cursor ni composicion), que pasa a
ser conocida por el motor (`is_known` case/acento plegado, sin `C`/`S`/autocorreccion,
ofrecida como prefijo `P`, en el pool de `next_words` y directa en
`predict_folded_ctx`; el core le asigna peso creciente por orden de insercion en
`user_add` y la exime de `exact_priority`). La app interpreta `user_add` como
triestado (`AddWordResult`: 1 anade, 0 no-op si el pack o una palabra de usuario
plegada ya la conoce, -1 rechaza); el servicio guarda al instante `lexicon.txt` y,
si el motor devuelve 0/-1, restaura los bytes previos exactos
(`UserLexiconStore.snapshotFile`/`restoreFile`, incluida la ausencia del fichero),
deja la palabra fuera del lexico (salvo que falle la reversion, motivo 6) y no la
cuenta como anadida; el aviso al usuario
es un `Toast` de `applicationContext` (sin permisos nuevos) con los textos
`add_word_*` via `AddWordFeedback` (Ajustes no tiene alta manual de palabras;
`UserDataManager.addLexiconWord` acepta un validador `AddWordResult?` y, sin el,
guarda la palabra como `PENDING_VALIDATION`); `ADD_WORD_FAILED` lleva en `value`
el motivo (`ADD_WORD_REASON_*`: 1 sin cambios, 2 fallo de guardado
`ADD_WORD_REASON_SAVE_FAILED`, 3 fallo de promocion `ADD_WORD_REASON_PROMOTION_FAILED`,
4 rechazo del motor, 5 no-op, 6 reversion fallida) y `replayPersonal` cuenta
anadidas/no-op/rechazadas en
`REPLAY_PERSONAL`/`REPLAY_PERSONAL_REJECTED` y `BloodEngine.lastReplayStats`.
El aprendizaje registra
pares/trigramas de palabras confirmadas (delta 1) y refuerza predicciones tocadas
(delta 4) con `prev1`/`prev2`; solo aprende palabras de letras Unicode de 1 a 32
escalares (`LearningStore.isLearnableWord`), refuerza `next_words`,
`P` contextual y el ranking contextual; la promocion automatica al diccionario
sigue las reglas de mas abajo (N=3 confirmaciones de palabras nuevas), respeta el
interruptor `learning_enabled` (default on), `Sugerencias`, flags y campos
restringidos (ver Privacidad), y no aprende en seleccion, borrados, cursor ni
sugerencias apagadas; debounce 750 ms con flush al cambiar de campo/pack y en
`onDestroy`, siempre en un ejecutor de fondo ordenado (`blood-learning`, un hilo;
`onDestroy` no bloquea el hilo principal: encola el flush pendiente y el shutdown
deja terminar las tareas ya encoladas). El `count` almacenado es el peso en `lastSeenEpochDay` y el decaimiento
se deriva al leer/registrar/rankear/replay con `effectiveCount(count, lastSeen,
today)` (semi-vida fija `HALF_LIFE_DAYS=30`: `count ushr (dias/30)`, bloques
parciales y dias futuros no decaen, >=31 bloques -> 0); `record` decae la fila
existente al dia actual antes de sumar y sella `lastSeen=today`; `merge` de
duplicados decae ambos al maximo de sus `lastSeen` antes de sumar y sella ese dia;
sin doble decaimiento al reabrir. `save(..., nowEpochDay)` compacta (caducadas >90
dias, `effectiveCount <= 0`, tope 4000, seleccion por `effectiveCount desc,
lastSeen desc, clave asc`; el fichero se escribe en orden de clave (`outputOrder`);
sin `now` solo normaliza para export/roundtrip; si el contenido formateado es
byte-identico al actual no reescribe y devuelve `true`); `entriesForReplay` entrega
`count` efectivo 1..1_000_000 a `replayPersonal`. Tras un chip aplicado
(`Replace`/`Insert`), si lo primero es `BACKSPACE` con el texto insertado justo
antes del cursor, `LearningUndo.decide` devuelve los refuerzos,
`LearningStore.penalize` resta 4 al peso decaido a hoy (suelo 0 elimina la fila y
poda) y el servicio reaplica personalizacion; cualquier otra senal desarma el undo.
Los datos viven solo en `filesDir/teclado_blood/user/<packId>/` (sin red, sin
diccionario de Android, `WRITE_USER_DICTIONARY` prohibido): `lexicon.txt`
(`blood-lexicon-v1`, 2000 palabras, 32 escalares/128 B; dedupe plegado
`UserLexiconStore.foldKey`: minuscula y sin tildes ES `áéíóúü`, conservando `ñ`
distinta de `n` como el `fold` del core, aplicado en `normalize`/`withWord`/
`withoutWord`/`containsWord`, prechecks de alta y importacion; `cafe` y `café` no
coexisten y un duplicado plegado cuenta `ALREADY_USER` sin escribir); `learning.tsv`
(`blood-learning-v2`, `prev2\tprev1\tnext\tcount\tlastSeenEpochDay`, 4000 filas,
count <= 1_000_000, caducidad 90 días sin uso, poda por utilidad; cota de fichero
`MAX_FILE_BYTES = 18 + 4000*(3*128+2+7+1+19+1)` = 1 656 018 B; el parser acepta v1
y lo fecha con el dia actual; el writer emite v2); `learning_blocklist.txt`
(`blood-learning-blocklist-v1`, minusculas, max 2000 FIFO, no se exporta);
`learning_promotions.tsv` (`blood-promotion-v1`, filas
`word\tcount\tlastSeenEpochDay\tstate`, max 4000 filas, count <= 1 000 000, cota
`MAX_FILE_BYTES = 19 + 4000*159` = 636 019 B, no se exporta). Escritura
atomica `.tmp`+`fsync`+rename; las operaciones de lexico no tocan `learning.tsv` ni
`learning_blocklist.txt`, pero `learning_promotions.tsv` es metadato compartido que
se actualiza al borrar/limpiar lexico, al importar lexico y en la reconciliacion;
las operaciones de aprendizaje pueden tocar filas `c` (o conservar lexico, `a` y `r`
en `clearLearning`) ademas de sus propios ficheros. `UserDataManager`
oculta en el snapshot caducadas, bloqueadas y las decaidas a 0 (`effectiveCount <= 0`,
igual que `load` con dia); `Borrar` una palabra aprendida la anade
a la lista negra y elimina sus filas (no vuelve a aprenderse); `Borrar todo` limpia
filas y lista negra. Cada operacion emite
`Intent(TecladoBloodService.ACTION_USER_DATA_CHANGED).setPackage(packageName)` en
try/catch y el servicio (`RECEIVER_NOT_EXPORTED` en API 33+) recarga, limpia cache
y reaplica (`replayPersonal`).

Concurrencia con Ajustes (`LearningFileGate`, `LearningPersistence`): todo I/O de
`learning.tsv` y `learning_blocklist.txt` (`LearningStore`/`LearningBlocklistStore`,
lecturas/escrituras de export/import y `deleteLearningWord`/`clearLearning`/
`snapshot` de `UserDataManager`) pasa por el lock reentrante de `LearningFileGate`;
las escrituras externas de Ajustes incrementan un epoch externo (`markExternalChangeLocked`)
bajo el mismo lock. `LearningPersistence` lleva `stateGateEpoch` y `generation`: los
saves se capturan en main en orden y se ejecutan FIFO en `blood-learning`, bajo el
lock del gate, solo si `generation` y epoch siguen vigentes (si no, el snapshot se
descarta sin escribir y sin limpiar `dirty`); un save en vuelo termina antes de un
clear/import/delete externo y los saves/reloads obsoletos no resucitan filas
borradas. El flush de otro pack A->B sigue completandose. `reload` lee bajo lock y
captura el epoch en la misma seccion critica; en main descarta el resultado si el
epoch cambio.

Promocion automatica al diccionario (`LearningPromotionStore`, logica pura,
`PromotionQueue`). Una palabra nueva (no en `lexicon.txt`, desconocida en todos los
packs instalados via `BloodEngine.isKnown` (incluye `extraKnownWords`) — consulta
sincrona acotada que se ejecuta en el hilo
`blood-engine` con timeout `IS_KNOWN_TIMEOUT_MS=500` y `false` conservador; el
servicio solo la invoca desde su hilo de promocion —, no
bloqueada, solo letras Unicode con 2..32 escalares y
`UserLexiconStore.isValidWord`) suma una confirmacion por cada commit de frontera
(`onCommitText` con `outcome.word` no vacio y `!outcome.hadSelection`) o Enter
(`onEditorAction` con `pendingWord` no vacio y sin seleccion) que ya pasa el gate
de aprendizaje (`previousWords != null`, `canLearn`, motor `READY`, pack activo,
`learning_enabled`); cuenta una vez por palabra aunque haya bigrama y trigrama, y
nunca cuenta chips, `+ Añadir`, undo/backspace, seleccion, campos privados o
restringidos, `noSuggestions`, sugerencias off ni aprendizaje off. `confirm` guarda
`c` con count 1..3 conservando la primera grafia confirmada (dedupe casefold
`Locale.ROOT`); al llegar a 3 promociona a `a` añadiendo al final del lexico con la
grafia confirmada si hay hueco (<2000). Con el lexico lleno solo desaloja filas `a`
cuya palabra este en el lexico, la de menor `(count asc, lastSeenEpochDay asc,
palabra plegada asc)`, y elimina esa palabra del lexico y su fila `a`; si no hay
fila `a` desalojable mantiene `c` con count 3 sin tocar el lexico (`LIMIT`). Nunca
desaloja palabras manuales (sin fila `a`) ni filas `r`. Confirmaciones posteriores
de una palabra `a` incrementan count (tope 1 000 000) y sellan `lastSeen`; una
palabra manual sin fila es no-op; filas `c`/`r` de una palabra ya en el lexico se
eliminan (pasa a manual); `r` y `knownInPack` son no-op. Si falla el guardado del
lexico no hay cambio; si falla promociones tras guardar el lexico se revierte el
lexico y, si la reversion tambien falla, se emite `USER_DATA_SAVE_FAILED` (value 1,
detail 3) y el servicio recarga la personalizacion; si el lexico cambia el servicio
llama `applyPersonalData()` sin reiniciar el motor. La confirmacion no corre en el
hilo principal: `confirmPromotion` captura pack, palabra y dia en la frontera/Enter y
encola en `PromotionQueue` (hilo de fondo unico `promotion-worker`, orden FIFO);
`isKnown` y `LearningPromotionStore.confirm` (con `fsync`) se ejecutan alli, y los
diagnosticos y el `applyPersonalData()` al cambiar el lexico se publican al hilo
principal; el hilo de UI nunca espera `isKnown` ni I/O, las confirmaciones encoladas
no se pierden (el shutdown deja terminar las ya encoladas) y un fallo solo emite diag.
`save` es atomico, omite
reescritura si los bytes formateados son identicos, caduca candidatas `c` con
`today - lastSeen > 90` dias (nunca `a`/`r`) y poda por encima de 4000 filas solo
filas no protegidas (nunca `a` con palabra en el lexico) por `(count asc,
lastSeenEpochDay asc, palabra plegada asc)`; el fichero se ordena por palabra
plegada ascendente y el parser exige cabecera `blood-promotion-v1` tolerando lineas
invalidas. `deleteLexiconWord` marca la palabra borrada como `r` (count 0,
`lastSeen=today`, grafia borrada) eliminando `c`/`a`, solo si existia y se borro
(si no, no-op sin crear `r`; diag detail 1 lexico / 2 promociones); `clearLexicon`
vacia lexico y promociones (learning y lista negra intactos); `deleteLearningWord`
elimina solo la fila `c` de esa palabra ademas de bloquearla (no toca lexico ni
`a`/`r`; detail 3 si falla); `clearLearning` limpia learning, lista negra y filas
`c`, conservando lexico, `a` (siguen siendo desalojables) y `r` (siguen rechazadas;
detail 3 si falla); `handleAddWordChip` elimina cualquier fila `c`/`a`/`r` de la
palabra con `LearningPromotionStore.removeWord` para que quede manual y nunca sea
desalojada. `LearningPromotionStore.reconcile`/`reconcileWithLexicon` (este solo
tras importar lexico) elimina filas `c`/`r` de palabras presentes en el lexico y
filas `a` huerfanas. Fallos de
promocion en el tecleo solo emiten diag existente y nunca rompen la escritura.

Exportar/Importar datos de usuario por SAF sin permisos (`ACTION_CREATE_DOCUMENT`/
`ACTION_OPEN_DOCUMENT`, request codes 4102-4105; 4101 sigue siendo importar pack).
Exportar muestra aviso de texto plano sin cifrar (la ubicacion puede ser una nube)
y escribe directo al URI SAF elegido (`writeExportFile`), sin recuentos; Importar
muestra confirmacion con recuentos y escribe atomico en local solo tras confirmar
(`applyImport`). `UserDataTransfer` (logica
pura): lexico `blood-lexicon-v1` (merge con clave plegada `foldKey` conservando la
grafia existente, recuentos added/existing/invalid/resultWords/totalRead, rechaza
resultado >2000 sin cambios); al importar en Ajustes `UserDataManager.importLexicon`
valida cada palabra con `addLexiconWord` y su validador opcional (sin motor vinculado
en Ajustes quedan `PENDING_VALIDATION` y se persisten como antes; `NOOP` cuenta ya
existente y `REJECTED`/`FULL`/`INVALID` no se persisten) y el resumen muestra
anadidas, ya existentes, no validas, pendientes y total leido; aprendizaje v2 o v1->v2
(merge decae cada duplicado al dia mas reciente
antes de sumar con tope 1 000 000 y conserva max lastSeen, poda 4000,
filtro/caducidad/peso efectivo/lista negra, max 4 MiB y 20 000 lineas, UTF-8
estricto). El lexico exportado no lleva metadatos y la exportacion no incluye
promociones ni candidatas; al importar lexico se reconcilian las promociones (las
palabras importadas quedan manuales y se eliminan `c`/`r` de palabras del lexico y
`a` huerfanas). Ajustes: la seccion APRENDIZAJE Y PALABRAS tiene la fila Mi
diccionario (recuento de palabras propias), la fila Aprendizaje local (recuento de
palabras aprendidas e interruptor persistente «Aprender de cómo escribes»,
`learning_enabled`, default on, fuera de `KeyboardSettings` como
`diag_traces_enabled`; apaga aprendizaje y personalizacion en vivo sin borrar datos
y al reactivarlo reaplica/replay) y la fila Palabras aprendidas; Mi diccionario y
Palabras aprendidas abren pantallas hijas (`Lexicon`/`LearningWords`); Aprendizaje
local solo aloja el interruptor. Mi diccionario (`Lexicon`) muestra resumen, Exportar/Importar,
lista con `Borrar` por palabra y `Borrar todo` con confirmacion; Palabras aprendidas
(`LearningWords`) muestra resumen, estadisticas (`%1$d palabras · %2$d contextos ·
%3$d máximo · se limpian solas tras 90 días sin uso`), Exportar/Importar, lista con
`Borrar` por palabra y `Borrar todo`; sin pack activo ambas muestran el aviso
`settings_user_data_no_pack`. Con pack activo Exportar e Importar estan siempre
visibles y `Borrar todo` aparece si hay palabras o filas; ya no existe el
interruptor «Mostrar palabras aprendidas» (la lista esta siempre visible); botones
por palabra con `trackBusy`.

Seccion APARIENCIA, color de acento y color de la letra por tema. En Ajustes, la
seccion APARIENCIA (tras DICCIONARIOS) contiene: Tema (Blood | Clasico, segmento en
fila), Forma de teclas (Gota | Cuadrado | Redondo, segmento compartido por ambos
temas) y dos filas («Color de acento» y «Color de la letra»; cada una con muestra,
valor hex o «Por defecto» y chevron; al tocarla abre su dialogo de rueda). TECLADO
conserva autocorreccion, sugerencias, tecla de idioma y moneda; no contiene Tema ni
Forma. Los overrides se guardan por tema
en `bloodboard_settings` con las claves `border_color_blood`/`border_color_classic`
(acento) y `text_color_blood`/`text_color_classic` (letra) (`KeyboardSettings.KEY_*`,
`ColorTarget`, `BorderColorUi`); valor canonico `#RRGGBB` en mayusculas
(`HexColor.normalize`/`KeyboardSettings.parseBorderColor`/`parseTextColor`, solo 6
digitos hex tras `#`, sin trim, alfa ni formas cortas); ausente, `null` o invalido
equivale al valor por defecto del tema (`BorderColorUi.defaultHex`: acento =
`keyBorder` de la paleta base, Blood `#DC1F3A`, Classic `#343230`; letra = `keyText`
del tema) y al guardar un `null` `KeyboardPreferences.putColorOverride` elimina la
clave. `KeyboardPalettes.forSettings(theme, borderColor, textColor)` devuelve la
paleta base intacta (mismos valores que `forTheme`) si no hay override valido; con
acento valido `C` conserva fondos, `keyFill` de letras, tecla de moneda dorada
(`CURRENCY_*`), `word*` (el subrayado de palabra desconocida sigue en rojo de
peligro), linea de la franja (`stripBorder`), radios y textos de popups/menu, y
aplica `C` a bordes y rellenos: en Blood `keyBorder=C`, `functionBorder`/`layerBorder`/
`enterBorder`/`shiftOnceBorder`/`shiftOnBorder`/`pressedBorder=C'` con
`C'=lerp(C, blanco, 0.15)`, `popupBorder=C` y revelado al pulsar
`pressRevealStart=C`->`pressRevealEnd=C'`; en Classic `keyBorder`/`functionBorder`/
`layerBorder`/`enterBorder`/`shiftOnceBorder`/`shiftOnBorder`/`popupBorder=C` y
`pressedBorder=C'`; en ambos temas `functionFill`/`layerFill`/`enterFill`/
`shiftOnceFill`/`stripPressedFill`/`popupSelectedFill`/`stripCorrectionText=C` y
`shiftOnFill=C'` (Mayus off/once/on, Borrar, ?123, Intro, chip pulsado, fila
seleccionada del menu/popup y texto de correccion de la franja usan el acento). Si hay
acento y no hay color de letra, los textos sobre rellenos tintados (`functionText`/
`layerText`/`enterText`/`shiftOnceText`/`shiftOnText`) eligen blanco o negro por mayor
contraste WCAG (`contrastTextOn`); si hay color de letra `T`, sobrescribe todos los
textos de teclas (`keyText`, `functionText`, `layerText`, `enterText`, `shiftOnceText`,
`shiftOnText`, `spaceText`, `hintText`) y manda sobre el auto-contraste; popups, menu y
resto de textos de la franja conservan los del tema. Sin overrides la paleta base no
cambia (Classic mantiene pressed/popup rojos). Cada tema recuerda sus dos colores al
cambiar de Tema y el IME aplica los cambios en vivo (`BloodKeyboardView.setSettings`
detecta tema, acento o letra).

Dialogos «Color de acento» y «Color de la letra» (`BloodSettingsActivity`,
`BorderColorUi`, `BorderPreviewView`, `ColorWheelView`, `ColorWheelMath`,
`DialogLayout`): preview en vivo con ambos overrides (letra, Enter, pulsada y popup),
rueda HSV (hue 0-360 grados horario desde +X, saturacion por distancia al centro),
deslizador Brillo 0-100, muestra + hex; Restablecer borra solo la clave del tema y
objetivo activos y vuelve a su valor por defecto (en el dialogo de letra se rotula
«Restablecer letra»); Hecho cierra. Guarda al soltar rueda o brillo, al Restablecer y
al cerrar (BACK, toque fuera o arrastre sin soltar); abrir y cerrar sin cambios no
crea claves (`BorderColorState.hasPendingChanges`/`overrideOnClose`). La ventana se
acota al area segura con `DialogLayout.dialogHeight` (min(90% de pantalla, alto
seguro - margen) y ancho 92%), el ScrollView usa peso 1 y los botones quedan en un pie
fijo siempre visible (probado en 1280x800). Cubierto por `ColorWheelMathTest` (18),
`BorderColorUiTest` (19), `DialogLayoutTest` (6) y ampliaciones en
`KeyboardSettingsTest` (23) y `BloodThemeTest` (25).

Diagnostico tecnico y trazas de escritura (`DiagnosticLog.kt`, `TypingTrace.kt`,
`TracePrivacy.kt`, `EditorSession`, `BloodSettingsActivity`, `TecladoBloodService`).
El servicio mantiene siempre activo un diagnostico tecnico local (sin preferencia
para apagarlo): `DiagnosticLog` (logica pura) guarda solo `DiagEvent` (enum cerrado
de 22 codigos: `APP_START`, `ENGINE_READY`, `ENGINE_UNAVAILABLE_LOAD`/`_PACK`/
`_INIT`/`_PERSONALIZATION`/`_EXCEPTION`, `EDITOR_CALLBACK_FAILED`,
`CATALOG_LOAD_FAILED`, `RECEIVER_REGISTER_FAILED`, `ADD_WORD_FAILED`,
`REPLAY_PERSONAL`, `REPLAY_PERSONAL_REJECTED` (`value` anadidas, `detail` no-op;
el segundo solo rechazadas), `LEARNING_FLUSH_FAILED`,
`USER_DATA_LOAD_FAILED`/`_SAVE_FAILED`/`_DELETE_FAILED`,
`PACK_IMPORT_FAILED`, `SETTINGS_EXPORT_FAILED`/`_IMPORT_FAILED`/`_CLEAR_FAILED`,
`SERVICE_DESTROY`) con `epochMs`, `value` y `detail` enteros, nunca texto del
usuario, rutas ni mensajes de excepcion; `APP_START` se registra en cada
`onCreate` con `value=appVersionCode()` y
`detail=AppStartInfo.encode(dirtySession, exitReason)` (bit 0 `DIRTY_SESSION` si
`LifecycleMarker.beginSession()` vio el marcador `session.marker` de una sesion
sin `onDestroy` limpio; bits 1.. indice en `AppStartInfo.EXIT_REASONS`: `UNKNOWN`,
`CRASH`, `CRASH_NATIVE`, `ANR`, `LOW_MEMORY`, `USER_REQUESTED`, `USER_STOPPED`,
`SIGNALED`, `PACKAGE_UPDATED`, `PACKAGE_STATE_CHANGE`, `PERMISSION_CHANGE`,
`EXCESSIVE_RESOURCE_USAGE`, `INITIALIZATION_FAILURE`, `DEPENDENCY_DIED`,
`EXIT_SELF`, `FREEZER`, `OTHER`, leido de
`ActivityManager.getHistoricalProcessExitReasons` en API 30+ y `UNKNOWN` en API
menor o sin historial; un motivo desconocido cae a `OTHER`); `SERVICE_DESTROY`
lleva `value=appVersionCode()` y `detail=bitmask` `ServiceDestroyReason`
(1 `FIELD_ACTIVE`, 2 `TRACE_ACTIVE`, 4 `TRACE_SUPPRESSED`), y `onDestroy` borra el
marcador (`LifecycleMarker.endSessionClean`) al cerrar limpio. La carga salta
codigos desconocidos por nombre; formato `bloodboard-diag-v1` en
`filesDir/teclado_blood/diag/events.tsv`,
tope 500 eventos y 64 KiB (poda los mas antiguos), escritura atomica
`.tmp`+`fsync`+rename y lectura que tolera lineas corruptas o truncadas;
`recordDiag` agrupa escrituras con flush diferido de 750 ms y `onDestroy` hace
flush en un ejecutor de fondo ordenado (`blood-diag`, un hilo; no bloquea el hilo
principal y el shutdown deja terminar las tareas encoladas). `onCreate` llama
`DiagnosticLog.loadAsync()` en `blood-diag`: lee y parsea `events.tsv` fuera del
hilo principal y fusiona los eventos de disco (anteriores) delante de los ya
registrados en memoria respetando ambos topes; `diskLoaded` hace idempotente la
carga (una segunda `loadAsync()` o un `load()` sincrono no duplican filas), un
`epoch` obsoleto descarta la carga pendiente, un fichero ausente o ilegible
conserva la memoria y `clear()` resetea `diskLoaded` a false (la carga encolada
tras el borrado lee el fichero ausente y no resucita eventos). La cabecera exportada
(`DiagnosticHeader`/`render`) anade cinco lineas solo digitos con contadores
agregados del diccionario de usuario del pack activo: `user_lexicon_words`,
`user_lexicon_len1to4`, `user_lexicon_len5to6`, `user_lexicon_len7to8` y
`user_lexicon_len9plus` (`UserLexiconStore.countWords`/`countsFor` por
`codePointCount` con buckets 1-4/5-6/7-8/>=9, suma == total, default 0; nunca
palabras; `BloodSettingsActivity.diagnosticHeader()` los calcula). Las trazas de escritura son opt-in (`KeyboardPreferences.KEY_TRACES_ENABLED`
= `"diag_traces_enabled"`, default `false`): `TraceRecorder` (logica pura) escribe JSONL
`bloodboard-traces-v2` en `filesDir/teclado_blood/traces/traces.jsonl`; la cabecera
lleva `format`, `app`, `app_code`, `android_api` y `abi`, y `t` es relativo en ms
desde la activacion (no se reinicia por campo; `START`/`STOP` delimitan segmentos).
Acciones v1: `START`, `LETTER`, `BOUNDARY`, `BACKSPACE`, `CHIP`, `ADD_WORD`,
`COMMIT`, `SELECTION`, `STOP`; v2 anade `RESULT` (fin de peticion al motor con
`request` `ForWord`/`ForNextWord`, `request_id` monotono, `latency_ms`, `outcome`
`ok`/`stale`/`error`/`cancelled`, `word`, `composition` y `chips`; `ok` entregado y
aplicado, `stale` descartado por token/texto, `error` motor `complete=false`,
`cancelled` pendiente sustituida; solo en `cancelled` lleva `cancel_reason`, token
cerrado de `TRACE_CANCEL_REASONS` (`newer_request`, `composition_changed`,
`field_changed`, `mode_changed`, `selection`, `close`, `other`; hoy el servicio
emite solo `newer_request` al sustituir la pendiente en `beginTracedRequest`; al
cargar, un string desconocido cae a `other` y un no-string invalida la entrada)),
`HOST` (resultado de operaciones al host con `op`
`chip_apply`/`sync_composition`/`reset_composition`, `ok` y `failed` con
`finish_composing`/`delete_surrounding`/`commit_text`/`set_composing`/
`set_composing_region`; en `chip_apply` ademas `decision` `Replace`/`Insert`/`Ignore`
y `delete_count`) y `STOP` con `reason` `field_end` (al cerrar campo, `endField`),
`disabled` (al desactivar trazas) o `destroy` (en `onDestroy`).
`RESULT`/`HOST`/`STOP` no leen el editor ni llevan snapshot de texto (`RESULT` pasa
`word`/`composition`/`chips` ya calculados, `HOST` claves de texto vacias y `STOP`
solo `t`/`action`/`reason`); `STOP` nunca se emite en
campo privado. Cada chip de estado se graba como
`{"kind","slot","label","origin","score"}` (`TraceChip(kind, slot, label, origin =
"unknown", score = 0L)`): `score` es aditivo y solo se serializa si es `> 0` (chips
sin score y trazas viejas conservan sus bytes exactos; ausente al cargar equivale a
0, un valor negativo o no-Long invalida la entrada y `sanitizeState` lo acota a
`>= 0`); `origin` es `pack`/`user`/`learned`/`unknown`: los chips `c`/`s`/`p` y
`NEXT_WORD` conservan el origen del motor, `ADD_WORD` y los chips de trazas viejas
sin el campo son `unknown`, y un `origin` no-string invalida el chip al cargar;
trazas sin `origin` cargan con `unknown`. El estado anade `strip_kind` (lista de
hasta 3 tokens cerrados, uno por hueco visible derivado de `visibleStripSlots`/
`stripKindOf`: `UNKNOWN` para la celda de palabra desconocida, `EMPTY`, `ADD`,
`NEXT_WORD`, `CORRECTION`, `SPLIT`, `PREFIX`; un token desconocido colapsa a
`OTHER`, ausente carga como lista vacia y una forma invalida — no-lista o item
no-string — rechaza la entrada) y `unknown_word` booleano (ausente = false, no
booleano rechaza la entrada); ambos se emiten en `RESULT`, `HOST` y lineas de
estado solo cuando `strip_kind` no esta vacio o `unknown_word` es true. Estado en acciones de texto: `textBefore` 256 escalares, `textAfter`
64, campos 64, max 8 chips, `char` 8, truncado por code points sin partir surrogados;
topes 20 000 eventos y 8 MiB. Carga compatible: acepta cabecera
`bloodboard-traces-v1` y `bloodboard-traces-v2` (otros formatos ignoran el fichero),
tolera lineas corruptas o truncadas y normaliza `STOP` sin `reason` a `disabled`; un
fichero v1 se reescribe como v2 en el siguiente flush. Coste contenido: `record`
cachea en memoria la linea serializada; cada accion de edicion captura un unico
`TraceTextSnapshot` reutilizado por sus eventos (el `COMMIT` del chip deriva el texto
sin IPC extra) y las lecturas ya cacheadas (0 IPC extra con trazas ON vs OFF);
`record` no espera serializacion, poda, fusion ni `fsync`: el trabajo pesado se
planifica y ejecuta fuera del lock (el calculo de bytes del rewrite se hace una vez
en el plan, y la poda valida el prefijo por identidad+secuencia en O(1) y reconstruye
en bloque, sin bucles por entrada bajo el lock); `flush` se ejecuta en un ejecutor
de fondo de un hilo (`blood-traces`)
con debounce de 750 ms, primera escritura/compactacion atomica
(temp+`fsync`+rename) y siguientes flush incrementales con append+`fsync`; `loadAsync`
lee el fichero fuera del hilo principal y fusiona los eventos previos; `clear()` y los
cambios de epoca invalidan cargas y flushes pendientes; `onDestroy` hace flush y apaga
el ejecutor (sin bloquear el hilo principal). Cambios compatibles de v2: `origin`
y `score` opcionales en chips, `word` en `BOUNDARY`/`COMMIT`, `STOP` `reason`
`destroy`, `cancel_reason` en `RESULT` `cancelled` y `strip_kind`/`unknown_word`
en el estado; acciones, topes, privacidad y carga de trazas v1 no cambian. El sink
`EditorSession.traceSink`
(`EditorTraceEvent`) solo se conecta con trazas activas y campo no privado;
`TraceStateBuilder` arma el estado (texto, palabra, composicion, `prev1`/`prev2`,
peticion, chips, pack, motor, autocorreccion/sugerencias). El servicio emite un unico
`START` por servicio/campo (`FieldStartTracker` no reinicia con la misma conexion
activa; al entrar en campo privado cierra antes el segmento con `STOP` `field_end`) y
`STOP` con `reason` al cerrar campo (`field_end`), desactivar (`disabled`) o destruir
(`destroy`, tras el `SERVICE_DESTROY`); `BOUNDARY enter` se emite tras el commit
con el snapshot posterior y `ADD_WORD` con el `text_before` de la accion; la franja y
la traza comparten `visibleStripSlots`. `BOUNDARY` y `COMMIT` llevan `word` explicito
capturado antes de limpiar la composicion: `commitBoundary` la composicion anterior,
Enter la composicion previa a `onEnter`, chip `Replace`/`Insert` el texto
comprometido sin el espacio final y la escritura directa el ultimo token;
`TecladoBloodService.traceState` sobrescribe `state.copy(word = event.word)` si
`event.word != null` (el snapshot posterior ya no la tendria). `TracePrivacy.isPasswordField`
(logica pura) considera privados los campos con `IME_FLAG_NO_PERSONALIZED_LEARNING`
y las variaciones password de texto (`password`/`visible_password`/`web_password`) y
numero (`number_password`): en ellos se suprime toda traza (se quita el sink, se
cancela el flush pendiente y no se emite `START`/`STOP` ni flush mientras siga
enfocado). Acciones de broadcast del servicio: `ACTION_USER_DATA_CHANGED`,
`ACTION_TRACE_SETTING_CHANGED` y `ACTION_DIAGNOSTIC_CLEARED`, atendidas por el
receptor existente registrado con `RECEIVER_NOT_EXPORTED` en API 33+;
`onTraceSettingChanged` aplica el cambio en vivo (`onTraceEnabledChanged`) y
`onDiagnosticCleared()` cancela los flushes diferidos y limpia memoria y fichero de
ambos registros sin tocar la preferencia ni el campo.
En Ajustes, la barra superior de la pantalla raiz muestra el boton de icono
Compartir diagnostico y trazas (`SettingsIcon.SHARE`, `settings_share`, siempre
visible): prepara fuera del hilo principal los textos
de diagnostico (`DiagnosticLog.render`) y, solo si hay trazas con eventos >0,
de trazas (`TraceRecorder.exportText`) en `cacheDir/share/`
(`bloodboard-diagnostico.txt` y `bloodboard-trazas.jsonl`), tras confirmacion de
texto plano que avisa si se envian trazas (cancelar no escribe la cache ni abre
el selector); escribe sin seguir symlinks (`CREATE_NEW`) y borra solo los dos
nombres permitidos de `cacheDir/share`, sin tocar `filesDir`; envia con
`ACTION_SEND_MULTIPLE` (`ClipData` + `EXTRA_STREAM`, `type=text/plain`,
`FLAG_GRANT_READ_URI_PERMISSION`, chooser) o `ACTION_SEND` si solo va el
diagnostico. `ShareExportProvider` es un `ContentProvider` propio minimo (sin
AndroidX; authority `primigenum.blood.keyboard.share`, `exported=false`,
`grantUriPermissions=true`, `openFile` solo lectura y solo para los dos nombres
permitidos directamente en `cacheDir/share`, rechazando symlinks y rutas fuera;
`getType` `text/plain`, `query` con `DISPLAY_NAME`/`SIZE`). La pantalla hija
DIAGNÓSTICO (`SettingsScreen.Diagnostics`, abierta desde la fila «Diagnóstico y
trazas» de la seccion SISTEMA) muestra introduccion,
resumen (`Diagnóstico: N eventos / B` y
`Trazas: activadas|desactivadas · N eventos / B`), boton Exportar diagnóstico
(confirmacion de texto plano; SAF 4106,
`bloodboard-diagnostico.txt`), boton Exportar trazas (confirmacion; si no hay
eventos avisa y no crea fichero; SAF 4107, `bloodboard-trazas.jsonl`), boton
Borrar con confirmacion (borra ambos ficheros y
emite `ACTION_DIAGNOSTIC_CLEARED`, sin tocar diccionarios, aprendizaje ni ajustes)
e interruptor «Grabar trazas de escritura (incluye lo que escribes)» al final
(con confirmacion de texto plano al activar; al desactivar aplica directo; persiste
la preferencia y emite `ACTION_TRACE_SETTING_CHANGED`). La personalizacion aplica
`PersonalizationSync` (sin replay completo si motor/pack/lexico/aprendizaje no
cambian; promocion con `userAdd` incremental; cambios externos/de pack/motor
fuerzan replay completo; cache: `clearCacheInternal()` se invoca en `start`, `close`, `replayPersonal`, `applyPersonalization` y `mutate`; `clearCache()` no tiene llamadas de produccion) y
`EditorSession` no reenvia `setComposingText` cuando texto y spans ya son la
presentacion actual, ni envia `setComposingText("")` con composicion vacia. El
analizador core (`scripts/analyze_traces_lib.ts`) separa epochs por retroceso de
`t`/`request_id` y reporta metricas por epoch, incluidos `result_chips` (chips de
todo `RESULT` con `by_origin`/`by_kind`; `origin` ausente o desconocido cuenta
`unknown`) y `add_word` (eventos, palabras distintas plegadas y `later_in_chips`
por epoch, sin cruzar epochs). El replay `scripts/replay_traces.ts --recorded` en
v2 usa solo chips de `RESULT` con `outcome=ok` (v1 conserva los de `LETTER`).

Arranque en caliente (`TecladoBloodService.onCreate`, `schedulePackPreparation`/
`applyPackPreparation`, `preparePack`): `onCreate` encola la preparacion en un
cuarto ejecutor FIFO `blood-start` junto a `blood-diag`, `blood-learning` y
`blood-traces`: `loadCatalog`, `PackStore.findInstalled` y `PackRules.load` corren
fuera del hilo principal y solo el resultado se aplica en main; un token monotono
`startupGeneration` y el flag `destroyed` descartan resultados obsoletos o
posteriores a `onDestroy` antes de crear motor o pisar catalogo/pack. `onDestroy`
invalida (`startupGeneration++`, limpia `packScanInFlight`/`pendingPackId`/
`pendingLanguageSwitch`, `startupExecutor?.shutdown()`). Un cambio de idioma
(`onSwitchLanguage`) con `catalog == null` se difiere en `pendingLanguageSwitch` y
`retryPendingLanguageSwitch` lo aplica una sola vez al llegar el catalogo;
`refreshPackIfChanged` reutiliza el escaneo en vuelo del mismo pack
(`packScanInFlight`/`pendingPackId`) sin duplicarlo. Queda I/O sincrono acotado en
`onCreate` (`LifecycleMarker`, `KeyboardPreferences`, `PackageManager`/
`ActivityManager` para `lastExitReason`). Los reinicios observados en traza real
son la recreacion normal del servicio Android (148 retrocesos de `t` en 20 000
eventos; 147/165 `SERVICE_DESTROY` con `detail=3`, `FIELD_ACTIVE|TRACE_ACTIVE`),
no un fallo propio; no hay hack OEM.

Identidad: `primigenum.blood.keyboard`, servicio
`primigenum.blood.keyboard/.TecladoBloodService`, `versionName 0.2.1-blood`,
`versionCode 38`, `minSdk 28`, `targetSdk 35`, release `arm64-v8a`.

## Estructura

- `app/src/main/java/primigenum/blood/keyboard/`: `TecladoBloodService` (IME y
  `styleComposingText` best-effort),
  `BloodKeyboardView` (dibujo y gestos), `KeyboardModel` (layouts, acciones,
  popups, `stripSlots`/`visibleStripSlots`/`stripKindOf`/`isTopOneRecommendation`),
  `BloodTheme` (`SuggestionStripHighlight`)/`KeyboardSettings`, `BloodSettingsActivity`,
  `PackCatalog`/`PackImporter`/`PackStore`, `BloodEngine`/JNI, `PromotionQueue`
  (hilo de promocion asincrona), `PersonalizationSync` (sin replay redundante), `SuggestionPolicy`
  (incluye `SuggestionKind.ADD_WORD`, `allowAddWord`, `placeInSlots`,
  `filterConfident`/`MIN_RELATIVE_CONFIDENCE_NUMERATOR`/`_DENOMINATOR`,
  `sanitizeStripChips`, `buildWordMenu`, `EditorFlags.editable`,
  `MIN_CORRECTION_SCALARS`, `MIN_AUTOCORRECT_LENGTH`,
  `ChipOrigin`, `NextWord`, `WordSession` (retencion next-word),
  `WireDecoder.parseSuggestEx` (4/5 campos) y
  `parseNextWords` (1/2 campos) y `CompositionSync`/`SelectionReconcile`),
  `WordMenuUiState` (`WordMenuInteraction`, `WordUnderline`, `WordTextFit`,
  `UnknownWordChipLayout` con `MARKER = "Nueva"`),
  `EditorSession`
  (edicion/cursor/seleccion puros sobre `Editor`/`SuggestionEngine`, con
  `FieldStartTracker`, readopcion de palabra, `tapWordMenuItem`,
  `compositionStyler`/`syncUnderlinedComposition`, `traceSink`/`EditorTraceEvent`
  y `TraceStateBuilder`),
  `LearningPolicy`, `UserLexiconStore`, `AddWordFeedback`, `AddWordNotice` (`AddWordNoticeLogic`/`AddWordNoticeLayout`), `LearningStore`, `LearningBlocklistStore`,
  `LearningFileGate`, `LearningPersistence`, `LearningPromotionStore`,
  `UserDataManager`, `UserDataTransfer`, `CursorGesture`, `MultiTouch`,
  `BorderColorUi`/`ColorTarget`, `BorderPreviewView`, `ColorWheelMath`, `ColorWheelView`,
  `DialogLayout` (colores de acento/letra por tema y dialogos),
  `PackSelection`/`SpaceLongPress`/`LanguageKeyLongPress` (logica pura de
  multi-diccionario) y `SpacePicker`/`SpacePickerGeometry`/`SpacePickerInteraction`
  (filas, geometria y toques del selector del espacio),
  `InstalledKnownWords` (indice puro de palabras conocidas de todos los packs),
  `SettingsPackRows` (modelo puro de filas/hero de DICCIONARIOS),
  `SettingsTokens`/`SettingsPanelViews` (tokens e iconos/segmentos del Panel Blood C),
  `DiagnosticLog`
  (`AppStartInfo`/`ServiceDestroyReason`/`LifecycleMarker`, eventos
  tecnicos sin texto), `TypingTrace`/`TraceRecorder` (trazas opt-in v1/v2), `TracePrivacy`
  (deteccion de campos privados), `ShareExport`/`ShareExportProvider` (compartir diagnostico/trazas con provider propio de solo lectura).
- `app/src/main/res/`: recursos, fuentes OFL y `xml/method.xml`.
- `app/src/main/jniLibs/`: binarios prebuilt para `arm64-v8a`:
  `libteclado_blood.so` (motor Blood 0.0.29: `next_words` con ranking
  suavizado/interpolado trigrama+bigrama+unigram y fallback unigrama determinista,
  calibracion de personalizacion, correccion contextual de palabras cortas,
  split de 1 errata, prefijos de usuario antes que el pack con promocion contextual
  acotada a `wlen >= 10` y `plen >= 2`, peso por recencia de palabras de usuario
  exentas de `exact_priority`, palabras de usuario en `next_words` y en
  `predict_folded_ctx`, filas bigram aprendidas en `next_words` solo con contexto de
  una palabra (`prev` vacio) y tope `LEARNED_P_SHARE_PCT = 4` en `P`/`C`
  contextuales, origen del chip en el wire, palabras de usuario como candidatos
  `C`/`S` con origen `u`, `user_add` triestado 1/0/-1 y optimizaciones de latencia
  sin cambio de salida (superficies plegadas precalculadas, dedupe de usuario en
  `next_ranked`, `scalar_distance` en banda); 472440 B,
  sha256 `a73e91ddd26da4bd64abbeeee3a995dfcd787947b042970e56980aa576e78c15`) y
  `libblood_jni.so` (14 funciones JNI, 13568 B, sha256
  `5c1633721edecb384d7914e82bbfe37c6bd1b667e58288d5d808bddba165fb75`); el stub
  `x86_64` de debug vive en `app/src/debug/jniLibs/` (`libteclado_blood.so` 5160 B,
  sha256 `19f7f14aa131e272115952a9ea77605394cfa035bdfa600a29bc8dab0d3fd155`;
  `libblood_jni.so` 12624 B, sha256
  `0ff4d5a13762811661db3b3fd263711287e4068d6b3eb6df0b472619b944964e`).
- `app/src/main/assets/`: `catalog.json` (packs ES 0.2.4, EN 0.2.0, RU 0.2.0; 1848 B,
  sha256 `65733384a660c229ef0ed0649d739c1b2ac120a19ee939b4bb3dac3057ff91bc`) y
  `licenses/`.
- `app/src/debug/`: `DebugActivity` y stub x86_64 del motor (solo debug).
- `app/src/test/`: tests JVM (JUnit 4); 48 suites, 1164 tests por variante
  (incluye `InstalledKnownWordsTest`, `PackSelectionTest`, `SpacePickerTest`,
  `SettingsPackRowsTest`, `SettingsTokensTest`; ultima ejecucion de gates; detalle
  por suite en los XML de `app/build/test-results/`).
- `jni/`: `blood_jni.c`, `teclado_blood.h` (header con
  `teclado_blood_suggest_ex_ctx` y las 6 funciones K14 `is_known`, `user_add`,
  `user_clear`, `learn`, `learn_clear`, `set_personalization`; 3444 B, sha256
  `6ac566d188f429ba3bff63554c799ecd75736e270145e9b14ddf81b040c2505f`) y
  `Android.mk` con la receta de `libblood_jni.so` a mano con el NDK (Gradle no
  compila codigo nativo).
- Documentacion: `README.md` (instalacion, uso, licencias), `NOTICE`, `LICENSE`.

El motor, formato de packs, C ABI y procedencia de datos estan en
`https://github.com/primigenum/bloodboard-core` (`PACK_FORMAT.md`, `eval/`).

## Comandos

Desde la raiz del repo (el wrapper de Gradle 8.9 esta incluido):

```sh
./gradlew :app:testDebugUnitTest :app:testReleaseUnitTest --offline --console=plain
./gradlew :app:assembleDebug --offline --console=plain
./gradlew :app:assembleRelease --offline --console=plain   # exige firma del mantenedor
./gradlew clean :app:assembleDebug :app:assembleRelease --offline --no-build-cache --rerun-tasks --console=plain
```

El rebuild limpio en una copia sin `build/`, `app/build/`, `.gradle/` ni `.kotlin/` debe dar
APKs y `mapping.txt` byte-identicos (0.1.30-blood, 0.1.31-blood, 0.1.32-blood y 0.1.33-blood
verificados; 0.2.1-blood verificado en release: APK y `mapping.txt`).

- La primera build necesita red para bajar AGP 8.7.3, Kotlin 2.4.0 y JUnit; despues
  `--offline` funciona.
- `assembleRelease` exige las 4 propiedades de firma (`claviaturaStoreFile`,
  `claviaturaStorePassword`, `claviaturaKeyAlias`, `claviaturaKeyPassword` en
  `~/.gradle/gradle.properties`); sin ellas falla a proposito. No hay keystore ni
  contrasenas en el repo.
- SDK Android: `ANDROID_HOME`/`ANDROID_SDK_ROOT` o `local.properties` (ignorado por
  git). El CI usa JDK 17, `platforms;android-35` y `build-tools;35.0.0`.
- Emulador/debug: instala
  `app/build/outputs/apk/debug/bloodboard-0.2.1-blood-debug.apk`, activa
  `primigenum.blood.keyboard/.TecladoBloodService` con `ime enable`/`ime set` y abre
  `DebugActivity` (`am start -n primigenum.blood.keyboard/.DebugActivity`). El
  stub x86_64 no ejecuta prediccion real.
- `libblood_jni.so` arm64: sigue la receta comentada en `jni/Android.mk` (NDK r28c;
  `NDK_LIBS_OUT` en un directorio temporal y copiar solo `libblood_jni.so` a
  `app/src/main/jniLibs/arm64-v8a/`, conservando el prebuilt `libteclado_blood.so`).
- Verificacion del APK liberado 0.2.0 (`bloodboard-0.2.0-blood.apk`, 1327561 B, sha256
  `3a2d278d6cff53f5feeabf1d0f12a64cafc3c43626c4d16722183e680dbf554d`): `aapt2
  dump permissions` (solo `package: primigenum.blood.keyboard`, 0 permisos),
  `aapt2 dump badging` (`versionCode='37' versionName='0.2.0-blood'`, minSdk 28,
  `targetSdk 35`, `ime`, `arm64-v8a`), `apksigner verify --min-sdk-version 26
  --verbose` (v2/v3 true; sin imprimir material de firma), `zipalign -c -v 4`
  (release y debug OK), `unzip -l` (42 ficheros, 1 dex `classes.dex` 428544 B sha256
  `0268585ad1634d6734adf47a2c8b1fa53c338ca602665b233bb1d5cef9cf334f`, sin packs
  ni `DebugActivity`; debug `bloodboard-0.2.0-blood-debug.apk` 4820916 B sha256
  `8a9f9b69e0a788d29c81b1954b1e4eec0f9f80b621f19196a811c373d719d654` con 45
  ficheros, 3 dex `2626000`/`9888`/`1126652` B y stub x86_64) y libs/catalog con
  hashes exactos (`libteclado_blood.so` `a73e91dd…` 472440 B,
  `libblood_jni.so` `5c163372…` 13568 B, stub `19f7f14a…`/`0ff4d5a1…`,
  `catalog.json` `65733384…` 1848 B); `mapping.txt` 3284163 B sha256
  `277c445c5bb78e97b173955da100f85197090b73a499f7ef49e22f8662964c91`. Rebuild
  limpio byte-identico (APKs release/debug y mapping) verificado historicamente
  solo para 0.1.33 (evidencia en `~/.cache/tmp/opencode/tarea-15b/`); copia
  firmada entregada en el directorio de la sesion (`bloodboard-0.2.0-blood.apk`).
- El repo core se valida con Bun: `bun scripts/validate_packs.ts` (manifiestos,
  hashes de payloads y zips publicados).

## Reglas

- **Privacidad**: 0 permisos, sin `INTERNET` ni codigo de red, sin telemetria ni
  subida automatica. Cualquier cambio que anada permisos o red esta prohibido. El
  diagnostico tecnico local esta siempre activo y no guarda texto del usuario (solo
  codigos `DiagEvent` e enteros: `bloodboard-diag-v1`, 500 eventos / 64 KiB en
  `filesDir/teclado_blood/diag/events.tsv`). Las trazas de escritura son opt-in
  (apagadas por defecto, `diag_traces_enabled`), guardan texto y predicciones en
  texto plano sin cifrar (`bloodboard-traces-v2`, carga v1 y la reescribe, `RESULT`/
  `HOST`/`STOP`, 20 000 eventos / 8 MiB en `filesDir/teclado_blood/traces/traces.jsonl`),
  solo en `filesDir` privado, exportables a mano por SAF o compartibles con el
  selector del sistema con aviso de texto plano (provider propio no exportado y
  grant de solo lectura, solo los ficheros de `cacheDir/share`), y borrables desde
  Ajustes;
  nunca se graban en campos de contraseña ni con `IME_FLAG_NO_PERSONALIZED_LEARNING`.
  El aprendizaje local y la personalizacion del motor solo se activan con
  `learning_enabled` on. En campos de contraseña (`TracePrivacy.isPasswordField`:
  password, visible_password, web_password y number_password) o con
  `IME_FLAG_NO_PERSONALIZED_LEARNING` no se aprende, no se promociona y el motor
  recibe `setPersonalization(false)`; al salir a un campo normal se restaura segun
  `learning_enabled`. Otros campos con `EditorFlags.from(...).noSuggestions`
  (email/URI y `number_password` en flags) bloquean aprendizaje y sugerencias
  (`canLearn`), pero la personalizacion solo depende de `learning_enabled`,
  `noPersonalizedLearning` y `isPasswordField`. El diccionario de usuario, el aprendizaje local, su lista negra (`learning_blocklist.txt`) y el registro de promociones (`learning_promotions.tsv`)
  viven solo en `filesDir` privado (`teclado_blood/user/<packId>/`), sin diccionario
  de Android (`WRITE_USER_DICTIONARY` prohibido), y se borran desde Ajustes; exportar
  por SAF solo escribe texto plano sin cifrar en la ubicacion elegida por el usuario
  y nunca incluye la lista negra ni las promociones.
- **Dependencias**: sin AndroidX/Compose; solo Kotlin/Java y JUnit 4 para tests.
  No anadir dependencias sin justificarlo.
- **No tocar el core al cambiar la app**: la app consume el C ABI y el formato de
  packs documentados en `bloodboard-core`; los cambios de motor van en su repo.
- **Packs**: no incrustar diccionarios en el APK; el import SAF valida tamano,
  SHA-256 y estructura del zip contra el catalogo y conserva el pack previo si
  falla. El `catalog.json` de la app debe ser identico al del core.
- **Logica pura testeable**: layouts, temas, politica de sugerencias, gestos,
  cursor, multitouch y popups se extraen a clases Kotlin sin Android y se cubren
  con tests JVM. Un fallo de logica no trivial lleva test. No tests de emision de
  logs; los tests cubren logica pura de formato, buffer, topes y privacidad.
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
