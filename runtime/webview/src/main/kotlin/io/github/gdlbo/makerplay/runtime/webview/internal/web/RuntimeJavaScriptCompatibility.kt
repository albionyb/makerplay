package io.github.gdlbo.makerplay.runtime.webview.internal.web

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

internal data class RewrittenJavaScript(
    val stream: InputStream,
    val length: Long,
)

internal fun rewriteBrowserIncompatibleJavaScript(
    path: String,
    source: InputStream,
): RewrittenJavaScript? {
    val isLogger = path.equals("js/libs/logger.js", ignoreCase = true)
    val isVorbisDecoder = path.equals("js/libs/vorbisdecoder.js", ignoreCase = true)
    if (!isLogger && !isVorbisDecoder) return null
    val bytes = source.use(InputStream::readBytes)
    val text = bytes.toString(StandardCharsets.UTF_8)
    val rewritten = when {
        isLogger -> text.replace(
            "return new URL(p, import.meta.url).pathname",
            "return new URL(p, document.baseURI).pathname",
        )
        // MZ's vorbisdecoder creates its decode Worker at script load and
        // installs no error handler on it. An uncaught worker error is then
        // reported to the window, Main.onWindowError stores it, and boot
        // stops on the error screen instead of starting Scene_Boot -- even
        // though Android WebView plays Ogg natively and WebAudio only uses
        // this decoder when canPlayOgg() is false. Guard the worker so a
        // decoder failure degrades to a decode error, never a dead game.
        else -> text.replace(
            Regex("""VorbisDecoder\.worker\s*=\s*new Worker\(\s*document\.currentScript\.src\s*\);"""),
            VORBIS_WORKER_GUARD,
        )
    }
    if (rewritten == text) {
        return RewrittenJavaScript(ByteArrayInputStream(bytes), bytes.size.toLong())
    }
    val output = rewritten.toByteArray(StandardCharsets.UTF_8)
    return RewrittenJavaScript(ByteArrayInputStream(output), output.size.toLong())
}

private const val VORBIS_WORKER_GUARD =
    "VorbisDecoder.worker=(()=>{" +
        "const stub={postMessage(m){const i=VorbisDecoder.instances&&VorbisDecoder.instances[m.id];" +
        "if(i&&!m.destroy)i.onMessage({data:[]});},addEventListener(){}};" +
        "const report=()=>console.warn(\"runtime.startup.recovery \"+JSON.stringify(" +
        "{stage:\"audio\",action:\"skip-vorbis-worker\",path:\"js/libs/vorbisdecoder.js\"," +
        "cause:\"worker-unavailable\"}));" +
        "try{const w=new Worker(document.currentScript.src);" +
        "w.addEventListener(\"error\",e=>{if(e.preventDefault)e.preventDefault();report();" +
        "VorbisDecoder.worker=stub;});return w;}catch(_){report();return stub;}})();"
