package com.example.ui.editor

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.json.JSONObject

class EditorBridgeHandle {
    internal var webView: WebView? = null
    internal var isLoaded: Boolean = false

    fun insertText(snippet: String) {
        val escaped = JSONObject.quote(snippet)
        webView?.post {
            if (isLoaded) {
                webView?.evaluateJavascript("window.ideInsertText($escaped);", null)
            }
        }
    }

    fun undo() {
        webView?.post {
            if (isLoaded) {
                webView?.evaluateJavascript("window.ideUndo();", null)
            }
        }
    }

    fun redo() {
        webView?.post {
            if (isLoaded) {
                webView?.evaluateJavascript("window.ideRedo();", null)
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun CodeEditorWebView(
    filePath: String,
    content: String,
    wordWrap: Boolean,
    bridgeHandle: EditorBridgeHandle,
    onContentChanged: (String) -> Unit,
    onSelectionChanged: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val currentFilePath by rememberUpdatedState(filePath)
    val currentContent by rememberUpdatedState(content)
    val currentWordWrap by rememberUpdatedState(wordWrap)
    val currentOnContentChanged by rememberUpdatedState(onContentChanged)
    val currentOnSelectionChanged by rememberUpdatedState(onSelectionChanged)

    var latestContentFromWeb by remember(filePath) { mutableStateOf(content) }
    var lastLoadedPath by remember { mutableStateOf("") }
    var lastLoadedWrap by remember { mutableStateOf(wordWrap) }

    val jsInterface = remember {
        object {
            @JavascriptInterface
            fun onCodeChanged(newText: String) {
                mainHandler.post {
                    latestContentFromWeb = newText
                    currentOnContentChanged(newText)
                }
            }

            @JavascriptInterface
            fun onSelection(selectedText: String) {
                mainHandler.post {
                    currentOnSelectionChanged(selectedText)
                }
            }
        }
    }

    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    useWideViewPort = false
                }
                setBackgroundColor(android.graphics.Color.parseColor("#0D1117"))
                addJavascriptInterface(jsInterface, "AndroidBridge")
                webViewClient = object : WebViewClient() {
                    override fun onPageFinished(view: WebView?, url: String?) {
                        bridgeHandle.isLoaded = true
                        val latestPath = currentFilePath
                        val latestText = currentContent
                        val latestWrap = currentWordWrap
                        val quoted = JSONObject.quote(latestText)
                        val ext = JSONObject.quote(latestPath.substringAfterLast('.', ""))
                        view?.evaluateJavascript(
                            "window.ideSetContent($quoted, $ext, $latestWrap);",
                            null
                        )
                        latestContentFromWeb = latestText
                        lastLoadedPath = latestPath
                        lastLoadedWrap = latestWrap
                    }

                    override fun onRenderProcessGone(
                        view: WebView?,
                        detail: RenderProcessGoneDetail?
                    ): Boolean {
                        bridgeHandle.isLoaded = false
                        return true
                    }
                }
                bridgeHandle.webView = this
                loadDataWithBaseURL("https://localhost/", EDITOR_HTML, "text/html", "UTF-8", null)
            }
        },
        update = { webView ->
            bridgeHandle.webView = webView
            if (bridgeHandle.isLoaded) {
                if (lastLoadedPath != filePath || content != latestContentFromWeb) {
                    latestContentFromWeb = content
                    lastLoadedPath = filePath
                    lastLoadedWrap = wordWrap
                    val quoted = JSONObject.quote(content)
                    val ext = JSONObject.quote(filePath.substringAfterLast('.', ""))
                    webView.evaluateJavascript(
                        "window.ideSetContent($quoted, $ext, $wordWrap);",
                        null
                    )
                } else if (lastLoadedWrap != wordWrap) {
                    lastLoadedWrap = wordWrap
                    webView.evaluateJavascript("window.ideSetWrap($wordWrap);", null)
                }
            }
        },
        onRelease = { webView ->
            bridgeHandle.isLoaded = false
            if (bridgeHandle.webView === webView) {
                bridgeHandle.webView = null
            }
            webView.stopLoading()
            webView.removeJavascriptInterface("AndroidBridge")
            webView.destroy()
        }
    )

    DisposableEffect(Unit) {
        onDispose {
            mainHandler.removeCallbacksAndMessages(null)
            bridgeHandle.isLoaded = false
            bridgeHandle.webView = null
        }
    }
}

private val EDITOR_HTML = """
<!DOCTYPE html>
<html>
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no" />
<style>
  :root {
    --bg: #0D1117;
    --surface: #161B22;
    --border: #30363D;
    --text: #E6EDF3;
    --muted: #8B949E;
    --kw: #A371F7;
    --str: #A5D6FF;
    --fn: #58A6FF;
    --num: #79C0FF;
    --cmt: #6E7681;
    --type: #FFA657;
  }
  * { box-sizing: border-box; }
  html, body {
    margin: 0; padding: 0;
    background: var(--bg);
    color: var(--text);
    height: 100%; width: 100%;
    overflow: hidden;
    font-family: ui-monospace, SFMono-Regular, Menlo, Monaco, Consolas, monospace;
  }
  .container {
    display: flex;
    height: 100%;
    width: 100%;
    overflow: auto;
    position: relative;
  }
  .gutter {
    min-width: 44px;
    padding: 12px 8px 12px 6px;
    text-align: right;
    color: var(--muted);
    background: var(--bg);
    border-right: 1px solid var(--border);
    font-size: 13px;
    line-height: 20px;
    user-select: none;
    position: sticky;
    left: 0;
    z-index: 3;
  }
  .editor-wrap {
    position: relative;
    flex: 1;
    min-height: 100%;
  }
  .highlight-layer, .code-input {
    margin: 0;
    padding: 12px 14px;
    font-family: inherit;
    font-size: 13px;
    line-height: 20px;
    tab-size: 4;
    letter-spacing: 0;
    border: 0;
    outline: none;
    width: 100%;
    min-height: 100%;
    white-space: pre;
    word-wrap: normal;
  }
  .wrap-on .highlight-layer, .wrap-on .code-input {
    white-space: pre-wrap;
    word-wrap: break-word;
  }
  .highlight-layer {
    position: relative;
    pointer-events: none;
    color: var(--text);
    z-index: 1;
  }
  .code-input {
    position: absolute;
    inset: 0;
    resize: none;
    background: transparent;
    color: transparent;
    caret-color: #58A6FF;
    z-index: 2;
    overflow: hidden;
  }
  .code-input::selection {
    background: rgba(88, 166, 255, 0.28);
  }
  .active-line-band {
    position: absolute;
    left: 0; right: 0;
    height: 20px;
    background: #161B22;
    pointer-events: none;
    z-index: 0;
  }
  .tok-kw { color: var(--kw); font-weight: 600; }
  .tok-str { color: var(--str); }
  .tok-cmt { color: var(--cmt); font-style: italic; }
  .tok-num { color: var(--num); }
  .tok-type { color: var(--type); }
  .tok-fn { color: var(--fn); }
</style>
</head>
<body>
<div id="container" class="container">
  <div id="gutter" class="gutter">1</div>
  <div class="editor-wrap">
    <div id="activeBand" class="active-line-band" style="top: 12px;"></div>
    <pre id="highlight" class="highlight-layer" aria-hidden="true"></pre>
    <textarea id="editor" class="code-input" spellcheck="false" autocomplete="off" autocorrect="off" autocapitalize="off"></textarea>
  </div>
</div>
<script>
  const editor = document.getElementById('editor');
  const highlight = document.getElementById('highlight');
  const gutter = document.getElementById('gutter');
  const container = document.getElementById('container');
  const activeBand = document.getElementById('activeBand');

  let currentExt = 'kt';
  let undoStack = [];
  let redoStack = [];
  let suppressNotify = false;

  function escapeHtml(str) {
    return str.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
  }

  function highlightCode(text) {
    let html = escapeHtml(text);
    // Comments
    html = html.replace(/(\/\/[^\n]*|#[^\n]*)/g, '<span class="tok-cmt">$1</span>');
    // Strings
    html = html.replace(/(&quot;.*?&quot;|".*?")/g, '<span class="tok-str">$1</span>');
    // Keywords
    html = html.replace(/\b(package|import|class|interface|object|data|sealed|enum|fun|val|var|override|private|public|internal|suspend|return|if|else|when|for|while|true|false|null|include|extern|void|int|std|cmake_minimum_required|project|add_library|target_link_libraries|plugins|android|dependencies|implementation|runs-on|steps|uses|with|run|name|on|jobs)\b/g, '<span class="tok-kw">$1</span>');
    // Numbers
    html = html.replace(/\b(\d+(\.\d+)?)\b/g, '<span class="tok-num">$1</span>');
    return html + '\n';
  }

  function updateView() {
    const val = editor.value;
    highlight.innerHTML = highlightCode(val);
    const lines = val.split('\n').length;
    let g = '';
    for (let i = 1; i <= lines; i++) g += i + '\n';
    gutter.textContent = g;
    editor.style.height = Math.max(highlight.scrollHeight, container.clientHeight) + 'px';
    updateActiveLine();
  }

  function updateActiveLine() {
    const pos = editor.selectionStart || 0;
    const lineIdx = editor.value.slice(0, pos).split('\n').length - 1;
    activeBand.style.top = (12 + lineIdx * 20) + 'px';
  }

  function reportSelection() {
    const start = editor.selectionStart || 0;
    const end = editor.selectionEnd || 0;
    const selected = start !== end ? editor.value.slice(start, end) : '';
    if (window.AndroidBridge && window.AndroidBridge.onSelection) {
      window.AndroidBridge.onSelection(selected);
    }
  }

  editor.addEventListener('input', () => {
    if (!suppressNotify) {
      undoStack.push(editor.value);
      if (undoStack.length > 60) undoStack.shift();
      redoStack = [];
      if (window.AndroidBridge && window.AndroidBridge.onCodeChanged) {
        window.AndroidBridge.onCodeChanged(editor.value);
      }
    }
    updateView();
  });

  editor.addEventListener('keyup', () => { updateActiveLine(); reportSelection(); });
  editor.addEventListener('click', () => { updateActiveLine(); reportSelection(); });
  editor.addEventListener('select', reportSelection);

  window.ideSetContent = function(text, ext, wrap) {
    currentExt = ext || 'kt';
    suppressNotify = true;
    editor.value = text || '';
    undoStack = [editor.value];
    redoStack = [];
    window.ideSetWrap(!!wrap);
    updateView();
    suppressNotify = false;
  };

  window.ideSetWrap = function(wrap) {
    if (wrap) container.classList.add('wrap-on');
    else container.classList.remove('wrap-on');
    updateView();
  };

  window.ideInsertText = function(snippet) {
    const start = editor.selectionStart || 0;
    const end = editor.selectionEnd || 0;
    const before = editor.value.slice(0, start);
    const after = editor.value.slice(end);
    editor.value = before + snippet + after;
    const nextPos = start + snippet.length;
    editor.selectionStart = nextPos;
    editor.selectionEnd = nextPos;
    editor.focus();
    editor.dispatchEvent(new Event('input'));
  };

  window.ideUndo = function() {
    if (undoStack.length > 1) {
      const cur = undoStack.pop();
      redoStack.push(cur);
      suppressNotify = true;
      editor.value = undoStack[undoStack.length - 1];
      updateView();
      suppressNotify = false;
      if (window.AndroidBridge) window.AndroidBridge.onCodeChanged(editor.value);
    }
  };

  window.ideRedo = function() {
    if (redoStack.length > 0) {
      const next = redoStack.pop();
      undoStack.push(next);
      suppressNotify = true;
      editor.value = next;
      updateView();
      suppressNotify = false;
      if (window.AndroidBridge) window.AndroidBridge.onCodeChanged(editor.value);
    }
  };
</script>
</body>
</html>
""".trimIndent()
