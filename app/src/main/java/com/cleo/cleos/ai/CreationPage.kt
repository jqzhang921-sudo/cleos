package com.cleo.cleos.ai

/** A fixed outer document owns the result. The untrusted srcdoc has an opaque origin. */
internal object CreationPage {
    private const val policy = "default-src 'none'; script-src 'unsafe-inline'; style-src 'unsafe-inline'; " +
        "img-src data:; font-src data:; connect-src 'none'; media-src 'none'; object-src 'none'; " +
        "worker-src 'none'; base-uri 'none'; form-action 'none'; "
    private fun escapeAttribute(text: String) = text.replace("&", "&amp;")
        .replace("\"", "&quot;").replace("<", "&lt;").replace(">", "&gt;")

    const val limit = 16384

    fun slot(messageId: Long, html: String): String {
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(html.toByteArray())
        return "$messageId-" + digest.joinToString("") { "%02x".format(it) }
    }

    // The first pet page already saves four stats every three seconds. Also capture
    // sleep and checkpoint on render, without changing the stored original HTML.
    private fun compatible(html: String): String {
        if ("window.cleosGetStorage(\"mimi\")" !in html ||
            "var hunger=55, mood=60, bond=20, asleep=false, ticks=0, cooldown=0;" !in html ||
            "ticks=g.ticks||0;" !in html) return html
        return html.replace("ticks=g.ticks||0;", "ticks=g.ticks||0;asleep=g.asleep===true;")
            .replace("bond:bond,ticks:ticks}", "bond:bond,ticks:ticks,asleep:asleep}")
            .replace("function render(){", """function render(){
                window.cleosSetStorage("mimi",{saved:true,hunger,mood,bond,ticks,asleep});""")
    }

    fun wrap(html: String, saved: String? = null): String {
        // Encode all saved data before embedding it in the script of the opaque frame.
        val encoded = java.util.Base64.getEncoder().encodeToString(
            (saved?.takeIf { it.length <= limit } ?: "{}").toByteArray()
        )
        val child = """
            <!doctype html><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="${policy}frame-src 'none'">
            <style>body{margin:0;font:16px system-ui;color:#242232;background:white}*{box-sizing:border-box}canvas,svg,img{max-width:100%}</style>
            <script>
            (() => {
              for (const key of ['RTCPeerConnection','webkitRTCPeerConnection','WebTransport','WebSocket','open']) {
                try { Object.defineProperty(window,key,{value:undefined,configurable:false,writable:false}); } catch {}
              }
              const store=Object.create(null);
              try {
                const decoded=new TextDecoder().decode(Uint8Array.from(atob('$encoded'), c=>c.charCodeAt(0)));
                Object.assign(store, JSON.parse(decoded));
              } catch {}
              let previous=JSON.stringify(store);
              window.cleosGetStorage = key => {
                const value=store[key];
                return value===undefined ? null : JSON.parse(JSON.stringify(value));
              };
              window.cleosSetStorage = (key,value) => {
                if(typeof key!=='string'||!key.length||key.length>80)return false;
                try {
                  const next=Object.assign(Object.create(null),store);
                  next[key]=JSON.parse(JSON.stringify(value));
                  const data=JSON.stringify(next);
                  if(data.length>$limit)return false;
                  if(data!==previous){
                    store[key]=next[key];
                    previous=data;
                    parent.postMessage({checkpoint:data},'*');
                  }
                  return true;
                } catch {return false;}
              };
              let last='', queued=false;
              window.cleosResult = text => {
                if (typeof text!=='string') return;
                last=text.slice(0,600);
                if (!queued) {
                  queued=true;
                  queueMicrotask(()=>{queued=false;parent.postMessage({result:last},'*')});
                }
              };
              addEventListener('error',()=>parent.postMessage({failed:true},'*'));
              addEventListener('unhandledrejection',()=>parent.postMessage({failed:true},'*'));
            })();
            </script>
        """.trimIndent() + compatible(html).replaceFirst(Regex("""^<!doctype\s+html\s*>""", RegexOption.IGNORE_CASE), "")
        return """
            <!doctype html><meta charset="utf-8">
            <meta http-equiv="Content-Security-Policy" content="${policy}frame-src 'self' about:">
            <meta name="viewport" content="width=device-width,initial-scale=1">
            <style>body{margin:0}iframe{border:none;width:100%;height:100%;position:fixed;inset:0}</style>
            <script>
              let cleosValue='',cleosFailed=false;window.cleosCheckpoint=null;
              addEventListener('message', e=>{
                if(e.source!==document.querySelector('iframe').contentWindow || e.origin!=='null')return;
                if(typeof e.data?.result==='string')cleosValue=e.data.result.slice(0,600);
                const data=e.data?.checkpoint;
                if(typeof data==='string' && data.length<=$limit) {
                  try {
                    const obj=JSON.parse(data);
                    if(obj && !Array.isArray(obj) && typeof obj==='object')window.cleosCheckpoint=data;
                  } catch {}
                }
                if(e.data?.failed===true)cleosFailed=true;
              });
            </script>
            <iframe sandbox="allow-scripts" referrerpolicy="no-referrer"
              allow="camera 'none'; microphone 'none'; geolocation 'none'; clipboard-read 'none'; clipboard-write 'none'; payment 'none'; fullscreen 'none'"
              srcdoc="${escapeAttribute(child)}"></iframe>
        """.trimIndent()
    }
}
