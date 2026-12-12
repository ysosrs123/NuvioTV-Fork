# **Arquitectura de Detección y Selección Exclusiva de Castellano en BalooTV**

Especificación técnica de referencia para la implementación del motor de aislamiento de Castellano (Español de España) sobre un fork de Nuvio (arquitectura Android / ExoPlayer Media3).

# **1\. Visión General: El Reto del Castellano en Ecosistemas Stremio/Nuvio**

En el ecosistema de addons basados en la especificación de Stremio (utilizados como fuente de datos en Nuvio), el estándar ISO-639 presenta una limitación crítica: asigna indistintamente los códigos `spa` e `es` tanto al Castellano (Español de España) como al Español Latinoamericano (ES-419 / regionalismos). Además, los agregadores de torrents y scrapers devuelven información fragmentada mediante cadenas de texto no estructuradas (`name`, `title`, `description`) generadas por indexadores heterogéneos.

Como resultado, la configuración convencional de reproductores (`setPreferredAudioLanguage("spa")`) genera una tasa inaceptable de falsos positivos, reproduciendo doblajes latinoamericanos en clientes que demandan exclusivamente doblaje ibérico.

Para resolver este problema con cero falsos positivos, la arquitectura de BalooTV implementa un pipeline determinista estructurado en cuatro capas de aislamiento progresivo:

```
Stream Ingest
     │
┌────▼────────────────────────────────────────────────────────┐
│ Capa 1: Desambiguación Léxica de Metadatos                 │
│         Vector consolidado + Firmas ES + Reglas Negativas   │
└────┬────────────────────────────────────────────────────────┘
     │
┌────▼────────────────────────────────────────────────────────┐
│ Capa 2: Filtrado Estricto y Scoring                         │
│         Priorización: Confirmado > Desambiguado > Purga     │
└────┬────────────────────────────────────────────────────────┘
     │
┌────▼────────────────────────────────────────────────────────┐
│ Capa 3: Probing de Cabeceras (MKV/MP4 HTTP Range)          │
│         Inspección real de pistas + Deducción Multi-Spanish │
└────┬────────────────────────────────────────────────────────┘
     │
┌────▼────────────────────────────────────────────────────────┐
│ Capa 4: Orquestación Media3 (ExoPlayer)                     │
│         TrackSelectionOverride + Subtítulos Forzados       │
└─────────────────────────────────────────────────────────────┘
```

1. **Detección positiva y desambiguación léxica:** Aislamiento preliminar a nivel de metadatos mediante análisis léxico, firmas de release groups españoles y descarte negativo de portales y terminología latinoamericana.  
2. **Filtrado estricto y puntuación (Scoring):** Segregación entre `Castellano Confirmado` y `Español Genérico`, ordenando los streams bajo un esquema numérico estricto y bloqueando fuentes no conformes.  
3. **Probing e inspección real de cabeceras:** Descarga parcial del contenedor (HTTP Range) para examinar la tabla real de pistas de audio y resolver ambigüedades mediante lógica deductiva en contenedores multipista.  
4. **Selección forzada y gestión en ExoPlayer:** Forzado a bajo nivel mediante `TrackSelectionOverride` sobre Media3, acoplamiento automático de subtítulos forzados (`forced subtitles`) y mecanismo de conmutación transparente (`SaltoFuente`) si el contenedor no cumple los requisitos.

# **2\. Capa 1: Detección y Desambiguación de Castellano en Metadatos (`ClasificadorIdioma.kt`)**

## **Vector de Entrada Consolidado**

Los metadatos provienen segmentados en el payload del stream de Stremio. La Capa 1 fusiona todos los campos relevantes en una sola entidad normalizada (mayúsculas, sin diacríticos y con caracteres separadores sustituidos por espacios):

\$\$V\_{stream} \= \\text{Norm}(addonName) \+ \\text{" "} \+ \\text{Norm}(stream.name) \+ \\text{" "} \+ \\text{Norm}(stream.title) \+ \\text{" "} \+ \\text{Norm}(stream.description) \+ \\text{" "} \+ \\text{Norm}(behaviorHints.filename)\$\$

## **Reglas de Detección Positiva**

El vector consolidado se evalúa en orden estricto de precedencia:

| Nivel de Certeza | Criterio de Coincidencia | Patrones / Expresiones Regulares |
| :---- | :---- | :---- |
| **Nivel 1: Máximo (Explícito)** | Marcas inequívocas de España y doblaje ibérico | `\b(CASTELLANO|CAST|ESPA(N|Ñ)OL DE ESPA(N|Ñ)A|SPAIN|ES-ES|SPANISH CASTILIAN)\b`, bandera `🇪🇸` |
| **Nivel 2: Alto (Uploaders)** | Firmas de release groups, trackers y uploaders españoles | `\b(HDO|HDTeam|HD-Spain|GrupoHDS|bypaulo|xusman|T3n3br1s|CartmanGold|ethan|Bryan_122|Durruti|Pixie|Fitipaldi)\b` |
| **Nivel 3: Alto (Formatos)** | Perfiles técnicos de montaje de la escena española | `\b(CAST(ELLANO)?\s*(5\.1|7\.1|2\.0|AC3|DTS|E-AC3)|DUAL\s*CAST)\b` |
| **Nivel 4: Intermedio (Ambiguo)** | Términos genéricos sujetos a validación negativa | `\b(ESP|SPANISH|ES)\b` |

## **Regla de Desambiguación Negativa para Etiquetas Ambiguas**

Si un stream activa únicamente el **Nivel 4** (ej. contiene `SPANISH` o `ESP`), se asume potencialmente contaminado con audio Latino. Se evalúa bajo una condición excluyente de contexto:

* **Marcadores léxicos latinos descartados:** `\b(LATINO|LAT|ES-LA|ES-419|MX|ARG|MEXICO|LATIN)\b` y la bandera `🇲🇽`.  
* **Portales y trackers latinos descartados:** `\b(CINECALIDAD|CUEVANA|PELISPLUS|COMPUCALITV|HACKSTORE|ELITETORRENT-LATINO)\b`.

Si el vector contiene alguna de estas etiquetas, el stream se descarta de forma fulminante. Si pasa la comprobación negativa, recibe el estado `CANDIDATO_AMBIGUO`, quedando obligado a superar la inspección de cabeceras de la Capa 3 antes de ser reproducido.

# **3\. Capa 2: Filtrado Estricto y Ordenación de Candidatos (`SelectorBalooTV.kt`)**

## **Funcionamiento del Modo Estricto (`SOLO_CASTELLANO`)**

Cuando el usuario activa el modo `SOLO_CASTELLANO` en BalooTV, el motor descarta cualquier stream clasificado como `NO_CASTELLANO`. El universo de candidatos se reduce a:

1. `CASTELLANO_CONFIRMADO` (cumple Niveles 1, 2 o 3).  
2. `CASTELLANO_AMBIGUO` (cumple Nivel 4 y pasa el filtro negativo de desambiguación).

## **Sistema de Puntuación (Scoring Engine)**

Los streams aprobados se ordenan según una función de puntuación determinista calculada por `SelectorBalooTV.kt`:

\$\$PuntajeTotal \= P\_{idioma} \+ P\_{cache} \+ P\_{resolucion} \+ P\_{color}\$\$

| Dimensión | Condición Técnica | Puntos Otorgados |
| :---- | :---- | :---- |
| **Idioma Base** | `CASTELLANO_CONFIRMADO` (Marca unívoca o Release Group) | \+100.000 |
|  | Dual / Multi con Castellano confirmado | \+80.000 |
|  | `CASTELLANO_AMBIGUO` (Genérico sin marcas latinas) | \+50.000 |
| **Disponibilidad** | Cached Debrid (Real-Debrid, AllDebrid, etc.) | \+10.000 |
| **Resolución** | 4K / 2160p (UHD) | \+4.000 |
|  | 1080p (FHD) | \+2.000 |
|  | 720p (HD) | \+500 |
| **Gama Dinámica** | Dolby Vision (DV / Profile 5, 7, 8\) | \+1.000 |
|  | HDR10 / HDR10+ | \+800 |

## **Gestión de Ausencia de Resultados**

Si la lista filtrada no arroja ningún candidato con puntuación mayor o igual a 50.000 puntos:

* Se cancela el pipeline de reproducción automática.  
* `TextoSinCastellano.kt` emite un estado de error estructurado hacia la UI: `"No se encontraron fuentes disponibles en Castellano (España) para este contenido"`.  
* Se evita cualquier degradación (fallback) hacia fuentes latinas o anglosajonas para preservar la integridad de la experiencia.

# **4\. Capa 3: Verificación Real del Archivo / Probing de Cabeceras (`ComprobacionFuente.kt`)**

## **Inspección Ligera Previa (HTTP Range Probing)**

Los metadatos externos de los torrents a menudo están desactualizados o adulterados. Para archivos etiquetados como ambiguos o fuentes `Multi`, BalooTV ejecuta un *probing* binario sin descargar el archivo completo:

1. Se abre una conexión HTTP con cabecera `Range: bytes=0-2097152` (2 MB iniciales) para leer el `EBML Header` y los elementos `Segment Info` y `Tracks` en contenedores Matroska (`.mkv`).  
2. Para contenedores MP4 (`.mp4`), si el átomo `moov` no se ubica al principio, se ejecuta una segunda petición `Range` contra los últimos 512 KB del archivo tras obtener su tamaño total con una consulta `HEAD`.

## **Lógica de Deducción en `AudioCastellano.kt`**

El analizador procesa la lista de pistas de audio detectadas dentro del contenedor bajo el siguiente árbol de decisiones:

```
Para cada pista con código ISO ∈ {"spa", "es", "es-ES"}:
  1. ¿El título contiene marcadores latinos ("latino", "lat", "mexico", "es-419")?
     ├── SÍ ──> Marcar pista como PISTA_LATINA (Descartar)
     └── NO ──> Continuar
  2. ¿El título contiene marcadores de España ("castellano", "spain", "es-es", "iberico")?
     ├── SÍ ──> Marcar pista como PISTA_CASTELLANO_CONFIRMADA
     └── NO ──> Continuar
```

**Deducción por Descarte en Contenedores Multi-Spanish:**  
Si un archivo MKV contiene exactamente dos pistas de audio con código `spa`:

* Pista 1: `title = "Español Latino"` (o clasificada como `PISTA_LATINA`).  
* Pista 2: `title = "Spanish"` o `title = ""` (vacío).

El motor deduce matemáticamente que la Pista 2 es **Castellano**, ya que la release distingue deliberadamente ambas variantes y ha segregado la pista latinoamericana. La Pista 2 es promovida a `PISTA_CASTELLANO_DEDUCIDA`.

## **Mecanismo de Salto Automático (`SaltoFuente.kt`)**

Si la inspección determina que el archivo contiene pistas en español pero **todas** están marcadas como `PISTA_LATINA`:

1. El enlace se marca como `INVALIDO_FALSO_POSITIVO` en la caché de la sesión.  
2. `SaltoFuente.kt` interrumpe la conexión y despacha al reproductor el siguiente mejor candidato de la lista de Capa 2\.  
3. El proceso es transparente y no requiere interacción del usuario.

# **5\. Capa 4: Selección Forzada en ExoPlayer y Subtítulos Forzados**

## **Selección Programática en AndroidX Media3**

El selector nativo de ExoPlayer falla cuando existen múltiples pistas con el código `spa`. Para garantizar la selección correcta, se intercepta `Player.Listener.onTracksChanged`:

```
override fun onTracksChanged(tracks: Tracks) {
    for (trackGroup in tracks.groups) {
        if (trackGroup.type == C.TRACK_TYPE_AUDIO) {
            for (i in 0 until trackGroup.length) {
                val format = trackGroup.getTrackFormat(i)
                if (AudioCastellano.esPistaCastellanoValida(format)) {
                    val override = TrackSelectionOverride(trackGroup.mediaTrackGroup, i)
                    player.trackSelectionParameters = player.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .addOverride(override)
                        .build()
                    return
                }
            }
        }
    }
}
```

## **Etiquetado Limpio en Interfaz (`EtiquetaPista.kt`)**

Se reemplazan las cadenas confusas de los metadatos internos por descriptores canónicos en la UI de selección de pistas:

* **Entrada cruda:** `Track 2: spa, AC3 6ch, "Spanish Castilian"`  
* **Salida UI:** `Castellano • 5.1 • AC3`

## **Gestión de Subtítulos Forzados (`SubtitulosCastellano.kt`)**

Cuando la pista de audio activa es Castellano:

1. Se desactivan los subtítulos completos de diálogos (`setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)`).  
2. Se activa selectivamente la pista que cumpla la bandera `C.SELECTION_FLAG_FORCED` asociada al código de idioma `spa` o que contenga en su etiqueta léxica los términos `Forzados`, `Forced` o `Carteles`. Esto asegura la correcta visualización de traducciones contextuales y textos en pantalla de idiomas secundarios sin mostrar transcripciones completas.

# **6\. Guía de Implementación en Kotlin para un Fork de Nuvio**

## **Modelos de Dominio (`ModelosCastellano.kt`)**

```
package tv.baloo.core.domain.model

enum class NivelConfianzaCastellano {
    CONFIRMADO,
    DEDUCIDO,
    AMBIGUO,
    NO_CASTELLANO
}

data class ClasificacionCastellano(
    val nivel: NivelConfianzaCastellano,
    val razones: List<String>
)

data class EvaluacionAudio(
    val indiceTrack: Int,
    val idiomaIso: String,
    val etiquetaPista: String?,
    val esCastellano: Boolean,
    val esForzado: Boolean = false
)

data class StreamCandidato(
    val id: String,
    val url: String,
    val vectorMetadatos: String,
    val puntuacion: Long,
    val clasificacion: ClasificacionCastellano
)
```

## **Clasificador de Metadatos (`ClasificadorCastellano.kt`)**

```
package tv.baloo.core.classifier

import tv.baloo.core.domain.model.ClasificacionCastellano
import tv.baloo.core.domain.model.NivelConfianzaCastellano
import java.text.Normalizer
import java.util.regex.Pattern

object ClasificadorCastellano {

    private val REGEX_CONFIRMADO = Pattern.compile(
        "\\b(CASTELLANO|CAST|ESPA(N|Ñ)OL DE ESPA(N|Ñ)A|SPAIN|ES-ES|SPANISH CASTILIAN)\\b|🇪🇸",
        Pattern.CASE_INSENSITIVE
    )

    private val REGEX_UPLOADERS_ES = Pattern.compile(
        "\\b(HDO|HDTeam|HD-Spain|GrupoHDS|bypaulo|xusman|T3n3br1s|CartmanGold|ethan|Bryan_122|Durruti|Pixie|Fitipaldi)\\b",
        Pattern.CASE_INSENSITIVE
    )

    private val REGEX_AUDIO_ES = Pattern.compile(
        "\\b(CAST(ELLANO)?\\s*(5\\.1|7\\.1|2\\.0|AC3|DTS|E-AC3)|DUAL\\s*CAST)\\b",
        Pattern.CASE_INSENSITIVE
    )

    private val REGEX_AMBIGUO = Pattern.compile(
        "\\b(ESP|SPANISH|ES)\\b",
        Pattern.CASE_INSENSITIVE
    )

    private val REGEX_DESCARTE_LATINO = Pattern.compile(
        "\\b(LATINO|LAT|ES-LA|ES-419|MX|ARG|MEXICO|LATIN|CINECALIDAD|CUEVANA|PELISPLUS|COMPUCALITV|HACKSTORE)\\b|🇲🇽",
        Pattern.CASE_INSENSITIVE
    )

    fun normalizarTexto(input: String?): String {
        if (input.isNullOrBlank()) return ""
        val descompuesto = Normalizer.normalize(input, Normalizer.Form.NFD)
        return descompuesto.replace("\\p{InCombiningDiacriticalMarks}+".toRegex(), " ")
            .replace("[^a-zA-Z0-9🇪🇸🇲🇽]".toRegex(), " ")
            .replace("\\s+".toRegex(), " ")
            .trim()
            .uppercase()
    }

    fun clasificar(vectorConsolidado: String): ClasificacionCastellano {
        val normalizado = normalizarTexto(vectorConsolidado)
        val razones = mutableListOf<String>()

        if (REGEX_CONFIRMADO.matcher(normalizado).find()) {
            razones.add("Marcador explícito de España localizado")
            return ClasificacionCastellano(NivelConfianzaCastellano.CONFIRMADO, razones)
        }

        if (REGEX_UPLOADERS_ES.matcher(normalizado).find()) {
            razones.add("Release group / Uploader español identificado")
            return ClasificacionCastellano(NivelConfianzaCastellano.CONFIRMADO, razones)
        }

        if (REGEX_AUDIO_ES.matcher(normalizado).find()) {
            razones.add("Patrón técnico de montaje de audio español detectado")
            return ClasificacionCastellano(NivelConfianzaCastellano.CONFIRMADO, razones)
        }

        if (REGEX_AMBIGUO.matcher(normalizado).find()) {
            if (REGEX_DESCARTE_LATINO.matcher(normalizado).find()) {
                razones.add("Descartado por presencia de marcadores latinos")
                return ClasificacionCastellano(NivelConfianzaCastellano.NO_CASTELLANO, razones)
            }
            razones.add("Marcador genérico sin términos latinos (Candidato a Probing)")
            return ClasificacionCastellano(NivelConfianzaCastellano.AMBIGUO, razones)
        }

        razones.add("Sin presencia de indicadores de Castellano")
        return ClasificacionCastellano(NivelConfianzaCastellano.NO_CASTELLANO, razones)
    }
}
```

## **Análisis y Deducción de Pistas de Contenedor (`AudioCastellano.kt`)**

```
package tv.baloo.core.parser

import androidx.media3.common.Format
import tv.baloo.core.classifier.ClasificadorCastellano
import tv.baloo.core.domain.model.EvaluacionAudio

object AudioCastellano {

    private val REGEX_PISTA_CAST = "(?i)\\b(CASTELLANO|SPAIN|ESPAÑA|IBERICO|EUROPEAN SPANISH|ES-ES|CAST)\\b"
    private val REGEX_PISTA_LAT = "(?i)\\b(LATINO|LAT|MEXICO|AMERICA|ES-419|ES-LA)\\b"

    fun deducirPistas(formatosAudio: List<Format>): List<EvaluacionAudio> {
        val candidatosEspanol = formatosAudio.mapIndexedNotNull { index, format ->
            val lang = format.language?.lowercase() ?: ""
            if (lang == "spa" || lang == "es" || lang == "es-es") {
                Pair(index, format)
            } else null
        }

        if (candidatosEspanol.isEmpty()) return emptyList()

        val evaluaciones = mutableListOf<EvaluacionAudio>()

        // Caso especial: Contenedor con 2 pistas 'spa' (Multi-Spanish)
        if (candidatosEspanol.size == 2) {
            val p1 = candidatosEspanol[0]
            val p2 = candidatosEspanol[1]
            val l1 = p1.second.label ?: ""
            val l2 = p2.second.label ?: ""

            val p1EsLatino = l1.contains(REGEX_PISTA_LAT.toRegex())
            val p2EsLatino = l2.contains(REGEX_PISTA_LAT.toRegex())

            if (p1EsLatino && !p2EsLatino) {
                evaluaciones.add(EvaluacionAudio(p1.first, "spa", l1, esCastellano = false))
                evaluaciones.add(EvaluacionAudio(p2.first, "spa", l2, esCastellano = true))
                return evaluaciones
            } else if (!p1EsLatino && p2EsLatino) {
                evaluaciones.add(EvaluacionAudio(p1.first, "spa", l1, esCastellano = true))
                evaluaciones.add(EvaluacionAudio(p2.first, "spa", l2, esCastellano = false))
                return evaluaciones
            }
        }

        // Evaluación individual estándar
        for ((index, format) in candidatosEspanol) {
            val etiqueta = format.label ?: ""
            val esLatino = etiqueta.contains(REGEX_PISTA_LAT.toRegex())
            val esCastellano = etiqueta.contains(REGEX_PISTA_CAST.toRegex())

            val resultado = when {
                esLatino -> false
                esCastellano -> true
                else -> true // Pista spa no contaminada
            }
            evaluaciones.add(EvaluacionAudio(index, format.language ?: "spa", etiqueta, esCastellano = resultado))
        }

        return evaluaciones
    }
}
```

## **Integración en Repositorio y ViewModel (`PipelinePlayback.kt`)**

```
package tv.baloo.player.orchestrator

import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.baloo.core.domain.model.NivelConfianzaCastellano
import tv.baloo.core.domain.model.StreamCandidato
import tv.baloo.core.parser.AudioCastellano
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

class GestorReproduccionBaloo(
    private val player: ExoPlayer,
    private val candidatos: MutableList<StreamCandidato>,
    private val alFallarStreams: () -> Unit
) {

    private var indiceActual = 0

    fun iniciarPipeline() {
        if (candidatos.isEmpty()) {
            alFallarStreams()
            return
        }
        configurarListenersExoPlayer()
        reproducirCandidatoActual()
    }

    private fun reproducirCandidatoActual() {
        if (indiceActual >= candidatos.size) {
            alFallarStreams()
            return
        }
        val candidato = candidatos[indiceActual]
        player.setMediaItem(androidx.media3.common.MediaItem.fromUri(candidato.url))
        player.prepare()
        player.play()
    }

    private fun configurarListenersExoPlayer() {
        player.addListener(object : Player.Listener {
            override fun onTracksChanged(tracks: Tracks) {
                var pistaCastellanoEncontrada = false
                val formatosAudio = mutableListOf<androidx.media3.common.Format>()
                val mapeoGrupos = mutableListOf<Pair<androidx.media3.common.TrackGroup, Int>>()

                for (group in tracks.groups) {
                    if (group.type == C.TRACK_TYPE_AUDIO) {
                        for (i in 0 until group.length) {
                            formatosAudio.add(group.getTrackFormat(i))
                            mapeoGrupos.add(Pair(group.mediaTrackGroup, i))
                        }
                    }
                }

                val evaluaciones = AudioCastellano.deducirPistas(formatosAudio)
                val pistaValida = evaluaciones.firstOrNull { it.esCastellano }

                if (pistaValida != null) {
                    val target = mapeoGrupos[pistaValida.indiceTrack]
                    val override = TrackSelectionOverride(target.first, target.second)

                    player.trackSelectionParameters = player.trackSelectionParameters
                        .buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, false)
                        .clearOverridesOfType(C.TRACK_TYPE_AUDIO)
                        .addOverride(override)
                        .build()

                    pistaCastellanoEncontrada = true
                    gestionarSubtitulosForzados(tracks)
                }

                // Salto automático si el stream carece de audio en Castellano
                if (!pistaCastellanoEncontrada && formatosAudio.isNotEmpty()) {
                    ejecutarSaltoFuente()
                }
            }

            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                ejecutarSaltoFuente()
            }
        })
    }

    private fun ejecutarSaltoFuente() {
        indiceActual++
        reproducirCandidatoActual()
    }

    private fun gestionarSubtitulosForzados(tracks: Tracks) {
        for (group in tracks.groups) {
            if (group.type == C.TRACK_TYPE_TEXT) {
                for (i in 0 until group.length) {
                    val format = group.getTrackFormat(i)
                    val lang = format.language?.lowercase() ?: ""
                    val esEspanol = lang == "spa" || lang == "es" || lang == "es-es"
                    val esForzado = (format.selectionFlags and C.SELECTION_FLAG_FORCED) != 0 ||
                            (format.label?.contains("forz", ignoreCase = true) == true)

                    if (esEspanol && esForzado) {
                        val override = TrackSelectionOverride(group.mediaTrackGroup, i)
                        player.trackSelectionParameters = player.trackSelectionParameters
                            .buildUpon()
                            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                            .clearOverridesOfType(C.TRACK_TYPE_TEXT)
                            .addOverride(override)
                            .build()
                        return
                    }
                }
            }
        }
        // Desactivar subtítulos completos si no existen pistas forzadas
        player.trackSelectionParameters = player.trackSelectionParameters
            .buildUpon()
            .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
            .build()
    }
}
```

## **Probing HTTP Asíncrono de Cabeceras (`ProbingTask.kt`)**

```
package tv.baloo.core.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL

object ProbingTask {

    suspend fun verificarCabeceraHttp(streamUrl: String): Boolean = withContext(Dispatchers.IO) {
        var connection: HttpURLConnection? = null
        try {
            val url = URL(streamUrl)
            connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "GET"
            connection.setRequestProperty("Range", "bytes=0-2097152") // 2 MB iniciales
            connection.connectTimeout = 4000
            connection.readTimeout = 4000
            connection.connect()

            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_PARTIAL || responseCode == HttpURLConnection.HTTP_OK) {
                val buffer = ByteArray(65536)
                val stream = connection.inputStream
                val leidos = stream.read(buffer, 0, buffer.size)
                return@withContext leidos > 0
            }
            false
        } catch (e: Exception) {
            false
        } finally {
            connection?.disconnect()
        }
    }
}
```




# **Arquitectura avanzada de verificación de audio en castellano para Android TV**

La evolución más eficaz sobre tu pipeline actual de cuatro capas consiste en transformarlo en una arquitectura de verificación progresiva que anteponga metadatos ligeros y consulta remota antes de tocar un solo megabyte de vídeo o invocar inferencia neuronal en el dispositivo. En lugar de descargar por defecto 2 MB iniciales de cada Matroska y depender únicamente de la heurística nominal por descarte, el cliente debe resolver primero los enlaces conocidos mediante un caché colaborativo indexado por infoHash y tamaño de archivo, complementar con la huella moviehash de 128 KB de OpenSubtitles, ejecutar un *probing* EBML quirúrgico navegando desde SeekHead hacia Tracks, Tags y Cues, puntuar muestras de subtítulos internos como proxy léxico y, únicamente ante pistas spa sin título o ambiguas, verificar el dialecto acústicamente en ONNX Runtime precedido por Silero VAD.  
El diseño en Android TV está estrictamente acotado por las limitaciones de hardware y por lagunas de evidencia empírica que obligan a calibrar el sistema como un motor probabilístico de puntuación y salto automático (SaltoFuente), nunca como bloqueos rígidos sin respaldo. Por un lado, dispositivos muy extendidos como el Chromecast con Google TV 4K (Amlogic S905D3) y la NVIDIA Shield TV cilíndrica (2019) operan con apenas 2 GB de RAM —frente a los 3 GB de Shield TV Pro y los 4 GB del Google TV Streamer 4K—, lo que hace inviable ejecutar modelos pesados como Whisper-Large o Wav2Vec2-XLSR en precisión completa durante la reproducción 4K HDR. Por otro lado, en la literatura técnica pública no existen *benchmarks* independientes que midan la latencia INT8 de modelos dialectales de español sobre Tegra X1 o Amlogic S905D3, ni estudios que cuantifiquen la tasa de concordancia entre créditos de estudios de doblaje en subtítulos y el dialecto real del audio en montajes P2P, ni catálogos públicos auditados de grupos y perfiles de *bitrate* exclusivos de plataformas españolas para 2024–2026.

## **1\. Clasificación acústica y fonética en tiempo real en Android TV**

### **Selección de modelos de identificación dialectal**

Para distinguir fonéticamente el español peninsular (contraste /θ/ frente a /s/ y prosodia ibérica) del español latinoamericano (seseo y patrones prosódicos americanos) cuando una pista spa carece de título, deben descartarse los clasificadores binarios de idioma general y los modelos LID de macrolengua. El clasificador público LatinAI/speech-accent-es-classifier (basado en facebook/wav2vec2-base-960h) únicamente distingue entre «Español» y «Otro», mientras que modelos multilingües como ECAPA-TDNN LID sobre VoxLingua107 (\~42 MB para 107 idiomas) identifican la lengua global (es), pero no sus variantes regionales. Tampoco existen en la documentación técnica consultada *checkpoints* públicos ni *benchmarks* validados para discriminar español peninsular frente a latinoamericano mediante **MediaPipe Audio Classifier** o **LiteRT**, por lo que la vía viable en producción se apoya en modelos adaptados de Hugging Face ejecutados sobre ONNX Runtime.  
Dentro del estado del arte entre 2023 y 2026 destacan tres familias arquitectónicas con evaluación específica sobre variedades del español. La primera es la familia **Voxlect** (2025–2026), que adapta Whisper-Large, Whisper-small (tiantiaf/voxlect-spanish-dialect-whisper-small, 90,4 millones de parámetros) y MMS-LID-256 (tiantiaf/voxlect-spanish-dialect-mms-lid-256) mediante LoRA y una cabeza clasificadora (convolución 1D más capas densas) para predecir seis dialectos del español: Peninsular, Mexicano, Chileno, Andino-Pacífico, Centroamericano/Caribeño y Rioplatense. Entrenados sobre CommonVoice-es y el corpus de español latinoamericano de Guevara-Rukoz et al., los autores excluyen segmentos inferiores a 3 segundos por aportar información acústica insuficiente para caracterizar el dialecto. Aunque el desglose detallado de Macro-F1 exclusivo de español para emisiones cortas (\<= 6 s) frente a largas (\> 6 s) no figura completo en los extractos de acceso abierto disponibles, Whisper-Large y MMS-LID-256 lograron el mejor rendimiento global en el *benchmark*; en una línea afín, un estudio publicado en *MDPI Applied Sciences* (2025) reportó un 91,67% de precisión y 91,52% de F1 en clasificación dialectal del español usando Whisper-L-v3-ES PTM con un clasificador MLP.  
La segunda opción pública es **Jzuluaga/accent-id-commonaccent\_xlsr-es-spanish** (SpeechBrain), que utiliza Wav2Vec 2.0 / XLSR con *statistical pooling* y pérdida NLL sobre audio mono a 16 kHz. Clasifica seis grupos donde uno corresponde a España (ESPANA SUR PENINSULAR \- ANDALUCIA EXTREMADURA MURCIA) y cinco a América Latina (MEXICO, ANDINOPACIFICO, CARIBE, RIOPLATENSE, CHILENO), pero registra una precisión de prueba de solo el 68,5% (versión de agosto de 2023\) y parte de una base pesada (wav2vec2-large-xlsr-53, 311 millones de parámetros). La tercera vía es **ECAPA-TDNN** con *additive angular margin loss*: aunque junto con Wav2Vec 2.0/XLSR ha alcanzado hasta un 95% de precisión en clasificación multilingüe de acentos (evaluada principalmente en inglés), no existe un *checkpoint* público preentrenado específico para dialectos del español listo para usar, por lo que requeriría entrenamiento propio sobre CommonVoice-es y muestras de doblaje cinematográfico. En consecuencia, tiantiaf/voxlect-spanish-dialect-whisper-small constituye el mejor punto de partida técnico si se exporta únicamente su *encoder* junto a la cabeza clasificadora a ONNX con cuantización INT8 (descartando el *decoder* autorregresivo de transcripción).

### **Viabilidad en hardware Android TV y detección de actividad vocal**

| Dispositivo objetivo | SoC y CPU | RAM total | Almacenamiento | Viabilidad operativa de inferencia acústica en 4K |
| :---- | :---- | :---- | :---- | :---- |
| Chromecast con Google TV 4K | Amlogic S905D3 (4x Cortex-A55 a 1,9 GHz) | 2 GB | 8 GB eMMC (\~4,4 GB libres) | Crítica. Solo viable descargando un modelo INT8 compacto bajo demanda y ejecutándolo antes o fuera de picos de búfer 4K para evitar expulsiones del *Low Memory Killer*. |
| NVIDIA Shield TV (2019 tubo) | Tegra X1+ (ARM64, GPU 256 núcleos) | 2 GB | 8 GB \+ microSD | Crítica por techo de 2 GB; inviable mantener modelos \>300 MB residentes junto a ExoPlayer y decodificadores HDR. |
| NVIDIA Shield TV Pro | Tegra X1 / X1+ (4x A57 \+ 4x A53) | 3 GB | 16 GB | Moderada. Admite modelos ligeros cuantizados INT8 en RAM si se descargan bajo demanda tras instalar la app. |
| Google TV Streamer 4K | CPU optimizada (+22% según especificaciones frente a generación previa) | 4 GB | 32 GB | Alta. Margen holgado para mantener Silero VAD y el clasificador en memoria durante los primeros segundos de reproducción. |

No existen *benchmarks* independientes en estos cuatro dispositivos para clasificación dialectal del español, pero las referencias disponibles en ARM64 permiten acotar el presupuesto de memoria. En Android, el paquete Whisper Tiny de sherpa-onnx declara un requisito de memoria de \~75 MB (\~146 MB en archivo comprimido), y las pruebas documentadas en un blog técnico sobre ARM64 (placa Turing Pi RK3588 con CPU whisper.cpp aprovechando instrucciones NEON) muestran que Whisper Tiny y Base consumen unos pocos cientos de megabytes de RAM mientras Whisper Small completo se mantiene por debajo de 1 GB. Para evitar que la música introductoria, los silencios o los efectos de sonido contaminen el clasificador, el audio debe filtrarse previamente mediante **Silero VAD v5** en ONNX Runtime: opera sobre audio PCM mono a 16 kHz en ventanas de 512 muestras (32 ms) y, según guías técnicas de desarrollo para Android, alcanza latencias submilisegundo. Solo cuando el detector acumula al menos 3,5–5 segundos de voz humana activa —cumpliendo el mínimo de 3 segundos establecido en Voxlect— se ejecuta una única inferencia del clasificador dialectal y se liberan los tensores temporales.

### **Extracción de muestras PCM antes o durante la reproducción**

La captura de PCM puede implementarse en dos modos complementarios según el presupuesto de latencia. En modo **pre-reproducción**, tras localizar el elemento Cues del MKV por HTTP Range, se solicita un bloque de audio de un punto avanzado de la película (por ejemplo, minuto 01:30–02:00 para esquivar cabeceras mudas) y se decodifica a PCM 16 kHz mono; dado que ffmpeg-kit fue archivado el 21 de abril de 2025, la decodificación software de pistas E-AC-3, AC-3, DTS-HD o TrueHD debe apoyarse en la extensión FFmpeg oficial de Media3 o en **NextLib** (io.github.anilbeesetti:nextlib-media3ext, activa hasta la versión 1.11.1-0.17.0 de finales de 2026). En modo **tiempo real sin penalización de arranque (*Zero-TTFF-Penalty*)**, se inicia la reproducción del candidato más probable e inyecta un TeeAudioProcessor en DefaultAudioSink que copia los *frames* PCM ya decodificados a un búfer circular, los reescala a 16 kHz mono y alimenta a Silero VAD en un hilo de fondo; si al completar 4 segundos de voz el modelo clasifica una variante latinoamericana con alta confianza (por ejemplo, \>= 0,75, umbral configurable a calibrar empíricamente), el reproductor cambia automáticamente de pista en archivos Dual o dispara SaltoFuente.  
class DialectAudioTapBuffer(  
    private val vadSession: OrtSession,  
    private val dialectSession: OrtSession,  
    private val onDialectDetected: (DialectResult) \-\> Unit  
) : TeeAudioProcessor.AudioBufferSink {

    private val targetSampleRate \= 16\_000  
    private val vadChunkSize \= 512 // 32 ms @ 16 kHz (Silero VAD v5)  
    private val requiredSpeechSamples \= targetSampleRate \* 4 // \> 3 s exigidos por Voxlect  
    private val speechAccumulator \= FloatArray(targetSampleRate \* 5\)  
    private var accumulatedCount \= 0  
    private var inputSampleRate \= 48\_000  
    private var inputChannels \= 2  
    @Volatile private var finished \= false

    override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {  
        inputSampleRate \= sampleRateHz  
        inputChannels \= channelCount  
        accumulatedCount \= 0  
        finished \= false  
    }

    override fun handleBuffer(buffer: ByteBuffer) {  
        if (finished) return  
        val mono16k \= downsampleAndMonoPcm16(buffer.asReadOnlyBuffer(), inputSampleRate, inputChannels)  
        var offset \= 0  
        while (offset \+ vadChunkSize \<= mono16k.size && \!finished) {  
            val chunk \= mono16k.copyOfRange(offset, offset \+ vadChunkSize)  
            if (runSileroVad(vadSession, chunk) \>= 0.55f) {  
                val space \= speechAccumulator.size \- accumulatedCount  
                val toCopy \= minOf(chunk.size, space)  
                System.arraycopy(chunk, 0, speechAccumulator, accumulatedCount, toCopy)  
                accumulatedCount \+= toCopy  
                if (accumulatedCount \>= requiredSpeechSamples) {  
                    finished \= true  
                    val sampleSlice \= speechAccumulator.copyOf(accumulatedCount)  
                    dispatchDialectInference(sampleSlice)  
                }  
            }  
            offset \+= vadChunkSize  
        }  
    }

    private fun dispatchDialectInference(pcm16k: FloatArray) {  
        // Ejecutar en CoroutineScope(Dispatchers.Default):  
        // Extraer log-Mel / waveform según el encoder Voxlect cuantizado a INT8  
        // Softmax sobre 6 clases: \[PENINSULAR, MX, CL, ANDINO, CARIBE, RIOPLATENSE\]  
        // Emitir resultado y liberar sesión/tensores en dispositivos de 2 GB RAM  
    }  
}

## **2\. Subtítulos incrustados como proxy de identificación del audio**

### **Inspección de pistas textuales (SRT y ASS) en clusters internos**

Cuando el audio spa carece de título o *tags* BCP-47, las pistas de subtítulos incrustados permiten inferir el origen de la edición mediante lectura selectiva de unos pocos kilobytes sin esperar a la descarga completa. No obstante, debe remarcarse una limitación fundamental: en la literatura técnica y en los estudios consultados no existe ninguna medición empírica que cuantifique la correlación exacta entre el dialecto o los créditos de estudio de una pista de subtítulos (como SDI Media Spain, Tecnison, Soundub o Deluxe Spain) y la variante dialectal del audio en lanzamientos P2P, donde son frecuentes los *remuxes* híbridos creados por aficionados combinando vídeo y subtítulos de un país con audio extraído de otra fuente. Por ello, este análisis debe actuar exclusivamente como una señal auxiliar ponderada dentro del *scoring* de Capa 2, nunca como criterio único de descarte frente a pruebas directas de audio.  
Para inspeccionar pistas S\_TEXT/UTF8 (SRT) o S\_TEXT/ASS durante el *probing*, tras identificar su TrackNumber en Tracks y localizar Cues, conviene realizar un salto puntual hacia un tramo central de diálogo (por ejemplo, minuto 10–15, evitando cabeceras mudas iniciales) y otro hacia el bloque final si se desean buscar créditos de traducción o adaptación, extrayendo únicamente los bloques SimpleBlock/Block asociados a ese TrackNumber. Sobre el texto decodificado (aplicando detección de codificación para tolerar pistas antiguas en Windows-1252/ISO-8859-1 además de UTF-8) se evalúan tres tipos de marcadores: morfosintaxis de segunda persona del plural (vosotros, os, desinencias verbales \-áis/-éis/-ís/-steis e imperativos en \-ad/-ed/-id frente a ustedes o voseo argentino/centroamericano como vos tenés, vení, decime, mirá), vocabulario diferencial de doblaje (coche, móvil, ordenador, piso, curro, tío, joder, vale frente a carro, celular, computadora, departamento, chamba, wey, boludo, platicar) y posibles menciones en cabecera/cierre ASS (\[Script Info\] o líneas de créditos con estudios españoles como SDI Media, Tecnison, Soundub o Deluxe).

### **Manejo de subtítulos gráficos PGS en Blu-ray**

En *remuxes* Blu-ray 1080p y 4K UHD, los subtítulos suelen almacenarse en formato gráfico S\_HDMV/PGS (.sup), lo que impide la lectura directa de texto y añade tres problemas documentados por desarrolladores de herramientas de extracción PGS como sub-convert: pistas marcadas con un código de idioma equivocado en el disco, pistas forzadas generadas por *rippers* como MakeMKV sin el atributo FlagForced activado, y errores de OCR en símbolos especiales (como confundir la nota musical ♩ con iJ).  
Para resolver estas pistas sin saturar la memoria ni bloquear el arranque en Android TV:

> 1. **Identificación heurística de forzados:** Cuando existan múltiples pistas PGS spa sin flag FlagForced, puede aplicarse la regla heurística utilizada en sub-convert, que etiqueta como forzadas aquellas pistas que contienen \<= 150 elementos de imagen en el flujo PGS completo.  
> 2. **OCR ligero selectivo:** Deben descartarse modelos basados en VLM como Florence-2 o MiniCPM-V recomendados en proyectos de escritorio (pgsocr), ya que exigen GPU dedicada con alta VRAM. En su lugar, tras reconstruir de 5 a 10 fotogramas de diálogo a partir de los segmentos binarios PGS, debe aplicarse **Tesseract OCR** con el paquete ligero tessdata\_fast/spa.traineddata (o ML Kit Text Recognition si está presente en el firmware de Google TV), validando después que el texto reconocido corresponde realmente al español —corrigiendo errores de etiquetado de idioma del disco— y tolerando ruido leve en caracteres especiales antes de calcular la puntuación dialectal.

object SubtitleDialectScorer {  
    private val esEsMarkers \= Regex(  
        """\\b(vosotros\|vosotras\|vuestro\|vuestra\|vale\|t\[ií\]o\|joder\|gilipollas\|m\[oó\]vil\|ordenador\|coche\|hostia\|ostras\|curro\|pasta)\\b""",  
        RegexOption.IGNORE\_CASE  
    )  
    private val esEsVerbEnding \= Regex("""\\b\\w+(?:\[áéí\]is\|steis\|ad\|ed\|id)\\b""", RegexOption.IGNORE\_CASE)  
    private val esEsStudioCredits \= Regex(  
        """\\b(sdi\\s\*media\\s\*spain\|tecnison\|soundub\|deluxe\\s\*spain)\\b""",  
        RegexOption.IGNORE\_CASE  
    )  
    private val esLatMarkers \= Regex(  
        """\\b(ustedes\|wey\|güey\|no manches\|chamba\|celular\|computadora\|carro\|departamento\|plata\|boludo\|che\|pibe\|vos\\s+\\w+\[áéí\]s\|ten\[eé\]s\|decime\|mir\[aá\]\|chinga\\w\*\|platicar)\\b""",  
        RegexOption.IGNORE\_CASE  
    )

    // Pesos heurísticos propuestos para desambiguar pistas 'spa' sin bloquear por sí solos  
    fun scoreSampledDialogue(lines: List\<String\>): Int {  
        if (lines.isEmpty()) return 0  
        val joined \= lines.joinToString("\\n")  
        val esHits \= esEsMarkers.findAll(joined).count()  
        val verbHits \= esEsVerbEnding.findAll(joined).count()  
        val studioHits \= esEsStudioCredits.findAll(joined).count()  
        val latHits \= esLatMarkers.findAll(joined).count()

        val delta \= (esHits \* 8\_000) \+ (verbHits \* 3\_500) \+ (studioHits \* 15\_000) \- (latHits \* 10\_000)  
        return delta.coerceIn(-40\_000, 40\_000)  
    }  
}

## **3\. Forensics de contenedores Matroska y escena española**

### **Metadatos profundos del estándar Matroska (RFC 9559\)**

Cuando un *scraper* internacional o un indexador renombra el torrent eliminando las firmas del grupo original, la especificación Matroska (IETF RFC 9559\) ofrece elementos internos que suelen sobrevivir intactos al reempaquetado. El hallazgo más crítico —omitido con frecuencia en *parsers* básicos— reside en la sección 5.1.4.1.20 de RFC 9559: el elemento **LanguageBCP47** tiene precedencia normativa obligatoria sobre el elemento clásico Language, hasta el punto de que la especificación ordena que cualquier elemento Language **debe ser ignorado** si LanguageBCP47 está presente en esa pista. Montajes recientes generados con herramientas modernas suelen mantener spa en Language por retrocompatibilidad e indicar explícitamente es-ES o es-419/es-MX en LanguageBCP47; leer LanguageBCP47 primero resuelve de forma determinista numerosos archivos mal etiquetados externamente.

| Elemento Matroska | Ubicación / ID RFC 9559 | Capacidad verificada en la especificación | Aplicación recomendada en el pipeline |
| :---- | :---- | :---- | :---- |
| LanguageBCP47 | \\Segment\\Tracks\\TrackEntry | Prevalece obligatoriamente sobre Language y permite distinguir etiquetas regionales (es-ES frente a es-419/es-MX). | Priorizar sobre Language (+100.000 si es-ES; descartar pista si es-419, es-MX, es-AR). |
| FlagCommentary | 0x55AF en TrackEntry | Vale 1 única y exclusivamente cuando la pista corresponde a comentarios. | Excluir la pista de la selección principal aunque esté etiquetada como spa/es-ES. |
| Tags | 0x1254C367 en Segment | Contenedor de metadatos etiquetados adjuntos al segmento o a pistas concretas. | Inspeccionar cadenas de comentarios o notas del *encoder* en busca de firmas de grupos españoles. |
| Chapters e Info | \\Segment\\Chapters, \\Segment\\Info | Almacenan la estructura de capítulos y la información global del segmento. | Utilizar como señal auxiliar si aparecen títulos localizados ("Capítulo 01"), sin invalidar por ausencia. |

Conviene precisar que respecto a identificadores específicos de bajo nivel como SegmentUID, TrackUID, MuxingApp, WritingApp o la fiabilidad comparativa de "Capítulo 01" frente a "Chapter 1", las fuentes técnicas consultadas confirman la existencia de los bloques contenedores Info y Chapters en la estructura Segment, pero no aportan evidencia empírica que valide esas cadenas como clasificadores independientes de origen español. En la práctica, herramientas estándar (mkvmerge, FFmpeg, MakeMKV) comparten los mismos valores de MuxingApp/WritingApp en montajes españoles e internacionales, por lo que SegmentUID resulta útil sobre todo como identificador secundario de deduplicación en caché, no como firma dialectal autónoma.

### **Perfiles de codificación y escena española (2024–2026)**

El análisis de los registros de lanzamientos publicados en comunidades españolas activas durante el periodo 2024–2026 (como DescargasDD) revela dos patrones estructurales de audio muy frecuentes en la distribución de lanzamientos WEB-DL en castellano. Por un lado, destaca el **perfil dual de compatibilidad E-AC-3 \+ AC-3**, muy extendido en montajes WEB-DL 1080p / m1080p / x265 10bits, donde la pista 1 es Castellano E-AC-3 5.1 a 640 Kbps y la pista 2 repite el mismo audio en AC-3 5.1 a 640 Kbps o 448 Kbps para asegurar compatibilidad con televisores antiguos. Por otro lado, los *rippings* directos de plataformas VOD suelen emplear **E-AC-3 5.1 a 256 Kbps** o **E-AC-3 JOC (Dolby Digital Plus con Dolby Atmos) a 576 Kbps** en 6 canales.  
En el ecosistema Stremio (AIOStreams, MediaFusion, Torrentio), la comunidad hispanohablante documenta que incluso configurando filtros por es-ES y Castellano, los agregadores devuelven con frecuencia ficheros duales que combinan Castellano y Latinoamericano, lo que confirma que la Capa 1 nunca debe confiar ciegamente en las etiquetas de idioma expuestas por el *addon*. Por otra parte, debe declararse con total transparencia una laguna de evidencia: debido al carácter cerrado de los *trackers* privados españoles y a la falta de auditorías abiertas, **no existe un catálogo público verificado** de nuevos *release groups* españoles, indexadores privados/públicos, patrones de Usenet y *remuxers* para 2024–2026, ni perfiles de *bitrate* y códecs verificados que distingan de forma inequívoca Movistar+, Atresplayer, Filmin y las ediciones Blu-ray de España más allá de los ejemplos de MediaInfo observados en lanzamientos públicos. En lugar de mantener listas estáticas propensas a quedar obsoletas o generar falsos positivos, la arquitectura más sólida consiste en construir un diccionario dinámico alimentado por el caché colaborativo: cuando un archivo renombrado quede confirmado como Castellano mediante LanguageBCP47 o clasificación acústica, el backend extrae automáticamente el sufijo tras guion del nombre original (o las cadenas en Tags) y promueve a diccionario verificado aquellos tokens que superen un umbral de repetición sin colisiones latinas.

## **4\. Correlación externa, moviehash y caché colaborativo**

Antes de invertir ancho de banda Debrid en descargar cabeceras de contenedores o ejecutar inferencia en el televisor, es posible resolver la identidad exacta del vídeo combinando la huella moviehash de OpenSubtitles con un caché comunitario propio.

### **Huella OpenSubtitles moviehash y límites de uso**

La API REST v1 de OpenSubtitles (https\://api.opensubtitles.com/api/v1) identifica cualquier fichero de vídeo mediante el algoritmo moviehash sin depender del nombre del torrent. Para calcularlo solo se necesita el tamaño exacto en bytes (fileSize, mínimo 128 KB) y descargar **128 KB en total**: los primeros 64 KB y los últimos 64 KB del archivo, interpretados como enteros sin signo de 64 bits *little-endian* sumados al propio fileSize y truncados a los 64 bits inferiores en 16 dígitos hexadecimales.  
Al implementar las consultas contra GET /subtitles, la documentación oficial exige tres precauciones críticas:

> 1. **Parámetros canónicos ordenados:** Todos los parámetros de la URL deben enviarse en minúsculas, en estricto orden alfabético (por ejemplo, ?imdb\_id=...\&languages=...\&moviehash=...), omitiendo valores por defecto y el prefijo tt en los IDs de IMDb; cualquier desviación provoca un HTTP 301 hacia la URL canónica que añade un viaje de red innecesario.  
> 2. **Cuotas y autenticación:** Cada llamada requiere Api-Key y un User-Agent propio y descriptivo (las cadenas genéricas suelen bloquearse). En el nivel gratuito, OpenSubtitles impone **5 peticiones por segundo por IP** (50 req/s en planes Pro) y **5 descargas anónimas diarias por IP**. Por ello, el cliente solo debe consultar metadatos de búsqueda (/subtitles) y evitar consumir descargas diarias de subtítulos salvo cuando no existan pistas internas que inspeccionar.  
> 3. **Estrategia combinada ante baja coincidencia de hash:** El equipo de OpenSubtitles advierte expresamente que la tasa de coincidencia exacta ("moviehash\_match": true) es baja porque muchos usuarios suben subtítulos sin vincular el hash del vídeo. La llamada debe incluir simultáneamente moviehash junto con imdb\_id o tmdb\_id (y parent\_imdb\_id, season\_number, episode\_number para episodios de series) y contrastar el campo release devuelto con el nombre de archivo original.

suspend fun computeOpenSubtitlesMovieHash(  
    url: String,  
    fileSize: Long,  
    httpClient: OkHttpClient  
): String? \= withContext(Dispatchers.IO) {  
    if (fileSize \< 131\_072L) return@withContext null // Mínimo 128 KB requeridos

    suspend fun fetchRange(start: Long, end: Long): ByteArray {  
        val req \= Request.Builder()  
            .url(url)  
            .header("Range", "bytes\=$start-$end")  
            .build()  
        return httpClient.newCall(req).execute().use { resp \-\>  
            if (\!resp.isSuccessful && resp.code \!= 206\) {  
                throw IOException("Range HTTP \${resp.code}")  
            }  
            resp.body?.bytes() ?: throw IOException("Empty range body")  
        }  
    }

    val headDeferred \= async { fetchRange(0L, 65\_535L) }  
    val tailDeferred \= async { fetchRange(fileSize \- 65\_536L, fileSize \- 1L) }

    var hash \= fileSize  
    val combineChunk \= { bytes: ByteArray \-\>  
        val bb \= ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE\_ENDIAN)  
        while (bb.remaining() \>= 8\) {  
            hash \+= bb.long // Suma en 64 bits equivalente a & 0xFFFFFFFFFFFFFFFF  
        }  
    }  
    combineChunk(headDeferred.await())  
    combineChunk(tailDeferred.await())

    String.format(Locale.US, "%016x", hash)  
}

### **Papel de TMDB, Trakt, MediaInfo público y caché colaborativo propio**

Respecto al resto de bases de datos externas planteadas, ni **TMDB** ni **Trakt** almacenan mapas de pistas internas de lanzamientos P2P individuales: operan a nivel de obra audiovisual (útil principalmente para aportar el tmdb\_id o imdb\_id exactos a las búsquedas de OpenSubtitles, aunque verificar si el idioma original de la obra es es con país de producción ES en TMDB sí permite bonificar producciones españolas nativas frente a doblajes). Asimismo, no se ha verificado en fuentes abiertas ninguna API comunitaria pública indexada por infoHash o moviehash que exponga volcados completos de MediaInfo con dialectos de audio preclasificados.  
La pieza que cubre ese vacío es un **caché colaborativo propio** ligero (por ejemplo, un servicio serverless con almacenamiento clave-valor) compartido entre las instalaciones de tu cliente. Su clave primaria es **infoHash:fileSize** —disponible directamente en la respuesta del addon Stremio sin necesidad de resolver el enlace Debrid ni descargar 128 KB— y su clave secundaria es **moviehash:fileSize** para descargas directas o Usenet sin infoHash. Cada entrada almacena el inventario compacto de pistas de audio (trackIndex, LanguageBCP47, FlagCommentary, códec, canales) y un estado de consenso (castellanoConfirmed más fuente de verificación: bcp47, subtitle\_proxy, acoustic\_ml o manual). Exigiendo consenso de al menos dos clientes independientes antes de consolidar clasificaciones inferidas por ML, los títulos populares se resuelven antes de iniciar la descarga en Debrid y se reduce drásticamente el consumo de peticiones simultáneas contra el proveedor Debrid.

## **5\. Optimización de latencia del probing y manejo de edge-cases en Media3**

### **Probing EBML quirúrgico mediante SeekHead y Cues**

Tu Capa 3 actual solicita un bloque fijo de Range: bytes=0-2097152 (2 MB). Este enfoque descarga datos de vídeo (Cluster) innecesarios cuando las cabeceras ocupan apenas unas decenas de kilobytes, y fracasa si el *muxer* ha escrito Tracks, Tags o Chapters al final del archivo. Sustituirlo por un parser EBML quirúrgico basado en RFC 9559 reduce el tráfico de red por candidato a unas pocas decenas de kilobytes:

> 1. **Lectura inicial mínima (16 KB):** Descargar bytes=0-16383 para leer la cabecera EBML, el inicio de Segment (registrando su *offset* base de datos) y el elemento **SeekHead** (0x114D9B74). Dentro de SeekHead figuran los pares SeekID \+ SeekPosition que indican la posición exacta dentro del segmento de Info, Tracks, Chapters, Tags (0x1254C367) y Cues (0x1C53BB6B).  
> 2. **Lectura dirigida de metadatos:** Si Info y Tracks son contiguos al principio del archivo, basta una única petición Range pequeña ajustada a su tamaño real; si Tracks, Tags o Cues se encuentran al final del fichero, se emiten peticiones Range exactas a esos *offsets* sin descargar fotogramas de vídeo.

### **Probing especulativo acotado y protección de cuotas Debrid**

Para reducir el *Time-To-First-Frame* sin provocar bloqueos del proveedor, el *probing* especulativo puede lanzarse en segundo plano al abrir la ficha del título, pero siempre sujeto a límites estrictos de concurrencia. En integraciones reales de Stremio y AIOStreams con servicios Debrid se han documentado bloqueos por límite de tasa (*rate-limiting*) cuando el cliente dispara ráfagas de peticiones HTTP simultáneas contra los enlaces resueltos. En consecuencia, el *scheduler* debe restringir el *probing* especulativo a los **Top-N candidatos ya cacheados en Debrid** (por ejemplo, Top-3), utilizando un semáforo global con un máximo de 2 peticiones Range concurrentes por dominio Debrid, cancelando de inmediato las corrutinas restantes en cuanto un candidato obtiene confirmación fuerte de Castellano y persistiendo el resultado en Room/SQLite por infoHash:fileSize.

### **Edge-cases críticos en Media3 / ExoPlayer**

| Formato o caso límite | Comportamiento en Media3 | Estrategia recomendada de filtrado y selección |
| :---- | :---- | :---- |
| Pistas de comentarios (spa) | Si la selección fuerza cualquier pista spa sin comprobar roles, puede reproducirse el comentario del director como audio principal. | Leer FlagCommentary (0x55AF) en el *probing* EBML y comprobar en onTracksChanged que Format.roleFlags no contenga C.ROLE\_FLAG\_COMMENTARY ni C.ROLE\_FLAG\_DESCRIBES\_VIDEO, además de filtrar etiquetas (commentary, comentario, director). |
| HLS (.m3u8) | Media3 soporta HLS con múltiples contenedores y formatos de muestra. | Descargar el manifiesto maestro (unos pocos KB) antes de preparar el reproductor; parsear las directivas \#EXT-X-MEDIA:TYPE=AUDIO inspeccionando LANGUAGE, NAME y CHARACTERISTICS para filtrar y puntuar pistas antes de descargar segmentos multimedia. |
| DASH (.mpd) | Soportado mediante media3-exoplayer-dash, exponiendo DashManifest en onTimelineChanged y AdaptationSet vía DashManifestParser. | Parsear el manifiesto XML .mpd (directamente con DashManifestParser o XML pull parser) evaluando lang, \<Label\> y \<Role value="commentary"/\> en cada \<AdaptationSet contentType="audio"\> antes de iniciar la descarga de segmentos. |
| Archivos .m2ts y Blu-ray .iso / BDMV | La documentación de formatos soportados de Media3 cubre contenedores estándar y streaming adaptativo, sin listar imágenes .iso completas ni estructuras de menú BDMV; para códecs Blu-ray como DTS-HD o TrueHD se requiere respaldo software con NextLib/FFmpeg. | Penalizar o descartar enlaces .iso sin extraer salvo cuando el servicio Debrid exponga directamente el .m2ts principal; en .m2ts directos, inspeccionar tablas PAT/PMT MPEG-TS para listar PIDs de audio y habilitar NextLib para decodificación DTS-HD/TrueHD. |

Como detalle relevante de mantenimiento en la rama 1.11.x de AndroidX Media3, en MatroskaExtractor se añadieron cambios de parseo de capítulos posteriores a la versión 1.10.1 que originaron regresiones de compatibilidad en algunos archivos bajo 1.11.0 y 1.11.1. Mantener el parser EBML ligero de Capa 3 desacoplado de MatroskaExtractor protege la lectura de LanguageBCP47, FlagCommentary y Chapters frente a incidencias puntuales del extractor de reproducción.  
fun selectBestCastellanoAudioOverride(  
    tracks: Tracks,  
    probedCommentaryTrackIds: Set\<String\>  
): TrackSelectionOverride? {  
    val audioGroups \= tracks.groups.filter { it.type \== C.TRACK\_TYPE\_AUDIO }  
    var bestCandidate: Pair\<Tracks.Group, Int\>? \= null  
    var bestScore \= Int.MIN\_VALUE

    for (group in audioGroups) {  
        for (i in 0 until group.length) {  
            if (\!group.isTrackSupported(i)) continue  
            val format \= group.getTrackFormat(i)  
            val lang \= format.language?.lowercase().orEmpty()  
            val label \= format.label?.lowercase().orEmpty()

            val isSpanish \= lang \== "spa" \|\| lang \== "es" \|\| lang.startsWith("es-")  
            if (\!isSpanish) continue

            val isCommentary \= (format.roleFlags and C.ROLE\_FLAG\_COMMENTARY) \!= 0 \|\|  
                (format.roleFlags and C.ROLE\_FLAG\_DESCRIBES\_VIDEO) \!= 0 \|\|  
                (format.id \!= null && format.id in probedCommentaryTrackIds) \|\|  
                label.contains("commentary") \|\| label.contains("comentario") \|\| label.contains("director")

            if (isCommentary) continue  
            if (label.contains("latino") \|\| lang \== "es-419" \|\| lang \== "es-mx" \|\| lang \== "es-ar") continue

            var score \= 0  
            if (lang \== "es-es" \|\| label.contains("castellano") \|\| label.contains("spain")) score \+= 1\_000  
            if (format.channelCount \>= 6\) score \+= 200  
            if (format.sampleMimeType \== MimeTypes.AUDIO\_E\_AC3\_JOC) score \+= 100

            if (score \> bestScore) {  
                bestScore \= score  
                bestCandidate \= group to i  
            }  
        }  
    }

    return bestCandidate?.let { (group, trackIndex) \-\>  
        TrackSelectionOverride(group.mediaTrackGroup, trackIndex)  
    }  
}

### **Hoja de ruta recomendada de despliegue**

Para maximizar la reducción de falsos positivos minimizando riesgos de rendimiento y memoria en televisores Android TV de 2 GB de RAM, conviene desplegar las mejoras en tres fases secuenciales:

> 1. **Fase 1 (determinista y de red):** Migrar el *probing* EBML al parseo por SeekHead, aplicar la precedencia normativa de LanguageBCP47, excluir FlagCommentary (0x55AF) en Capa 3 y Capa 4, añadir pre-filtrado de manifiestos HLS/DASH y activar el caché colaborativo por infoHash:fileSize junto a moviehash (128 KB).  
> 2. **Fase 2 (proxy textual):** Incorporar el muestreo puntual de pistas SRT/ASS (y la heurística de \<= 150 imágenes para pistas PGS forzadas junto a Tesseract tessdata\_fast) para puntuar marcadores morfológicos y léxicos en archivos spa sin título.  
> 3. **Fase 3 (verificación acústica selectiva):** Integrar Silero VAD v5 y el *encoder* cuantizado a INT8 derivado de Voxlect (whisper-small podado) en ONNX Runtime, ejecutado mediante TeeAudioProcessor únicamente sobre enlaces que permanezcan ambiguos tras las fases anteriores y descargado bajo demanda en dispositivos con al menos 3 GB de RAM.

#### **Obras citadas**

1\. How to Build a Movie Subtitle Finder CLI with Python and the, https\://blog.opensubtitles.com/opensubtitles/how-to-build-a-movie-subtitle-finder-cli-with-python-and-the-opensubtitles-api 2\. Matroska, https\://www\.iana.org/assignments/matroska 3\. matroska-specification/ebml\_matroska.xml at master \- GitHub, https\://github.com/ietf-wg-cellar/matroska-specification/blob/master/ebml\_matroska.xml 4\. matroska package \- github.com/coding-socks/matroska \- Go Packages, https\://pkg.go.dev/github.com/coding-socks/matroska 5\. Silero VAD — Android — Soniqo Docs, https\://soniqo.audio/es/guides/vad/android 6\. VAD Silero Operator \- LOPs, https\://docs.dotsimulate.com/operators/pipelines/vad\_silero/ 7\. SHIELD TV Product Specs, https\://images-eu.ssl-images-amazon.com/images/I/91MdTAryG-S.pdf 8\. Nvidia Shield TV y Shield TV Pro 2019 \- Xataka Android, https\://www\.xatakandroid.com/gadgets-android/nvidia-shield-tv-2019-caracteristicas-precio-ficha-tecnica 9\. Google Chromecast 4K \- Cirkularis, https\://www\.cirkularis.com/products/google-chromecast-con-google-tv-4k 10\. Chromecast Google TV Streamer 4K 32GB Wi-Fi Bluetooth Dolby, https\://www\.pccomponentes.com/chromecast-google-tv-streamer-4k-32gb-wi-fi-bluetooth-dolby-atmos-hdr10-blanco 11\. LatinAI/speech-accent-es-classifier \- Hugging Face, https\://huggingface.co/LatinAI/speech-accent-es-classifier 12\. State of the art where the audio gets hard., https\://ai.ciil.org/release/anuvani-lid/ 13\. CrispStrobe/CrisperWeaver: On-device speech-to-text Flutter app, https\://github.com/CrispStrobe/CrisperWeaver 14\. VoxCog: Towards End-to-End Multilingual Cognitive Impairment, https\://arxiv.org/html/2601.07999v1 15\. \[KDD 2026\] Voxlect: A Speech Foundation Model Benchmark for, https\://github.com/tiantiaf0627/voxlect 16\. Voxlect \- Whisper-Small \- a tiantiaf Collection \- Hugging Face, https\://huggingface.co/collections/tiantiaf/voxlect-whisper-small 17\. Voxlect: A Speech Foundation Model Benchmark for ... \- arXiv, https\://arxiv.org/html/2508.01691v1 18\. (PDF) Voxlect: A Speech Foundation Model Benchmark for, https\://www\.researchgate.net/publication/394293439\_Voxlect\_A\_Speech\_Foundation\_Model\_Benchmark\_for\_Modeling\_Dialects\_and\_Regional\_Languages\_Around\_the\_Globe 19\. Advancing Spanish Speech Emotion Recognition \- MDPI, https\://www\.mdpi.com/2076-3417/15/8/4340 20\. BSC-LT/hubert-base-ca-2k \- Hugging Face, https\://huggingface.co/BSC-LT/hubert-base-ca-2k 21\. Submitted to INTERSPEECH \- arXiv, https\://arxiv.org/pdf/2305.18283 22\. Exploring Large Acoustic Pretrained Models for Accent, https\://huggingface.co/papers/2305.18283 23\. runanywhere/sherpa-onnx-whisper-tiny.en \- Hugging Face, https\://huggingface.co/runanywhere/sherpa-onnx-whisper-tiny.en 24\. Whisper.cpp \+ Piper TTS on ARM64: Local Voice AI on RK3588, https\://turingpi.com/whisper-cpp-piper-tts-arm64-turing-pi-rk3588/ 25\. Solving Android Voice AI VAD and Vosk Conflicts with 400ms ... \- Zenn, https\://zenn.dev/diced/articles/vad-vosk-deferred-dispatch-android?locale=en 26\. Could not find com.arthenica:ffmpeg-kit-full:6.0-2 \[closed\], https\://stackoverflow.com/questions/79600161/could-not-find-com-arthenicaffmpeg-kit-full6-0-2 27\. NextLib Media3 Extensions \- io.github.anilbeesetti \- Maven Repository, https\://mvnrepository.com/artifact/io.github.anilbeesetti/nextlib-media3ext 28\. Releases · anilbeesetti/nextlib \- GitHub, https\://github.com/anilbeesetti/nextlib/releases 29\. Built and shipped an 11 MB native Android video player (Kotlin \+, https\://www\.reddit.com/r/vibecoding/comments/1yes5y1/built\_and\_shipped\_an\_11\_mb\_native\_android\_video/ 30\. Media3 \| Jetpack \- Android Developers, https\://developer.android.com/jetpack/androidx/releases/media3 31\. Media3 ExoPlayer PCM Audio Interception: Fix & Guide, https\://www\.weblineglobal.com/blog/media3-exoplayer-pcm-audio-interception/ 32\. Use ExoPlayer to extract raw audio and video frames for custom, https\://github.com/androidx/media/issues/2416 33\. Project to convert PGS to SRT using optical character recognition, https\://www\.reddit.com/r/jellyfin/comments/1r4u912/project\_to\_convert\_pgs\_to\_srt\_using\_optical/ 34\. pgsocr \- PyPI, https\://pypi.org/project/pgsocr/ 35\. OCR-based conversion of PGS subtitles to SRT \- GitHub, https\://github.com/wydengyre/pgs-to-srt 36\. Matroska Element Specification, https\://www\.matroska.org/technical/elements.html 37\. oxideav-mkv \- Lib.rs, https\://lib.rs/crates/oxideav-mkv 38\. La Vida Breve (Miniserie) \[MVPLUS WEB-DL 1080p\] \[Castellano, https\://descargasdd.org/showthread.php?t=494235 39\. Yo no moriré de amor (2026) \[WEB-DL m1080p\]\[Castellano EAC3, https\://descargasdd.org/showthread.php?t=571368 40\. Yo no moriré de amor (2026) \[WEB-DL 1080p X265 10bits, https\://descargasdd.org/showthread.php?t=571552 41\. Flow (2024)\[WEB-DL m1080p\]\[Sin Dialogo EAC3 5.1\]\[Animación\], https\://descargasdd.org/showthread.php?t=470535 42\. Bluey T.3 \[DSNP WEB-DL 1080p\]\[Dual 5.1+SUBS\]\[200MB\]\[VS\]\[37, https\://descargasdd.org/archive/index.php/t-313041.html 43\. Marbella T.1 \[MVPLUS WEB-DL 1080p\] \[Castellano ... \- DescargasDD, https\://descargasdd.org/showthread.php?t=441973 44\. Imposible filtrar streams para obtener solo Español (España) \- Reddit, https\://www\.reddit.com/r/StremioEnEspanol/comments/1t3f49q/imposible\_filtrar\_streams\_para\_obtener\_solo/ 45\. ether/docs/user-guide.md at main · braedonsaunders/ether \- GitHub, https\://github.com/braedonsaunders/ether/blob/main/docs/user-guide.md 46\. Configure AIOStreams para que el idioma latino esté por encima del, https\://www\.reddit.com/r/StremioEnEspanol/comments/1nnbfz4/configure\_aiostreams\_para\_que\_el\_idioma\_latino/ 47\. The Complete Developer's Guide for Subtitle Integration \- Apidog, https\://apidog.com/blog/opensubtitles-api/ 48\. opensubtitles-api/README.md at master \- vankasteelj \- GitHub, https\://github.com/vankasteelj/opensubtitles-api/blob/master/README.md 49\. OpenSubtitles provide easy to use API \- Ivanovo, https\://zderadicka.eu/opensubtitles-provide-easy-to-use-api/ 50\. Proper Flow and Quotas for Integration Into Free App? \- Open Subtitles, https\://forum.opensubtitles.com/t/proper-flow-and-quotas-for-integration-into-free-app/8038 51\. opensubtitlescom package \- github.com/mediactl/clustarr/pkg, https\://pkg.go.dev/github.com/mediactl/clustarr/pkg/subtitles/providers/opensubtitlescom 52\. Stremio on Android is doing multiple requests for streaming URLs, https\://github.com/Stremio/stremio-bugs/issues/2091 53\. MatroskaExtractor crashes with NPE on nested ChapterAtom, https\://github.com/androidx/media/issues/3438