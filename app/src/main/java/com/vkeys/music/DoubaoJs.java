package com.vkeys.music;

import java.util.Locale;

/**
 * JavaScript injected into the 豆包 WebView.
 *
 * <p>The site is a React SPA over a <b>ProseMirror/tiptap</b> editor, so:</p>
 * <ul>
 *   <li>the prompt cannot be assigned with {@code textarea.value}; it has to be inserted into the
 *       {@code contenteditable} node through a real {@code beforeinput}/{@code input} pair;</li>
 *   <li>"send" is the composer's submit button, found by walking up from the editor;</li>
 *   <li>the answer is streamed, so completion is decided by the absence of a stop button plus a
 *       closed JSON payload, never by a fixed wait.</li>
 * </ul>
 *
 * <p>Every script is a single self-contained IIFE that ends in a short status token or a JSON
 * object, so the Java side reacts without parsing HTML. User text goes through
 * {@link #json(String)}, never string concatenation.</p>
 */
final class DoubaoJs {

    /**
     * 豆包's sidebar titles the conversation after the first message. Asking this way makes the
     * title contain "音乐", which is what {@link #findMusicConversation()} looks for next time.
     */
    static final String OPENING_LINE = "这是一次音乐推荐对话，请在标题里带上「音乐」两个字。";

    private DoubaoJs() {
    }

    /** Serialises a Java string as a JavaScript string literal. */
    static String json(String value) {
        StringBuilder sb = new StringBuilder("\"");
        String text = value == null ? "" : value;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                case '<':
                    sb.append("\\u003c");
                    break;
                case '>':
                    sb.append("\\u003e");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    // ---------------------------------------------------------------------------
    // The shared helper prelude
    // ---------------------------------------------------------------------------

    /**
     * Helper functions injected before every payload.
     *
     * <p>{@code isQuestion} is the core defence against the bug that put "歌名/歌手" on the list:
     * the user's own bubble contains the schema template, so it must never be mistaken for the
     * answer.</p>
     */
    private static String prelude() {
        return "(function(){"
                + "function txt(n){return (n&&n.innerText)?n.innerText.trim():'';}"
                + "function isQuestion(t){"
                + "  if(!t){return false;}"
                + "  if(t.indexOf('的title')>=0){return true;}"
                + "  if(t.indexOf('只回复一个 JSON')>=0){return true;}"
                + "  if(t.indexOf('不要重复我提到')>=0){return true;}"
                + "  return t.indexOf('\\\"title\\\":\\\"歌名\\\"')>=0;"
                + "}"
                + "function hasSongs(t){return t.indexOf('\\\"songs\\\"')>=0;}"
                + "function balanced(t){"
                // Return the first complete {...} whose songs array closes, or ''.
                //
                // Completion must not depend on the text literally ending with '}]': 豆包 renders
                // the message through several nodes, so the accumulated innerText can carry a
                // trailing fragment after the JSON. A closed array is the real signal.
                + "  var at=t.indexOf('\\\"songs\\\"');"
                + "  if(at<0){return '';}"
                + "  var start=t.lastIndexOf('{',at);"
                + "  if(start<0){start=t.indexOf('{');}"
                + "  var depth=0,ins=false,esc=false,arrayClosed=false;"
                + "  for(var i=start;i<t.length;i++){"
                + "    var c=t.charAt(i);"
                + "    if(ins){"
                + "      if(esc){esc=false;}else if(c==='\\\\'){esc=true;}"
                + "      else if(c==='\\\"'){ins=false;}"
                + "      continue;"
                + "    }"
                + "    if(c==='\\\"'){ins=true;}"
                + "    else if(c==='['){arrayClosed=false;}"
                + "    else if(c===']'){arrayClosed=true;}"
                + "    else if(c==='{'){depth++;}"
                + "    else if(c==='}'){"
                + "      depth--;"
                + "      if(depth===0&&arrayClosed){return t.substring(start,i+1);}"
                + "    }"
                + "  }"
                + "  return '';"
                + "}"
                + "function answerText(){"
                // Collect every candidate and keep the one holding the most content.
                //
                // The earlier "last receive_message wins" rule was wrong: while 豆包 streams, that
                // bubble first holds only its "搜索了 3 个关键词" header plus a bare '{', and the
                // JSON body lives in a sibling/child node that the rule kept discarding. The real
                // answer is simply the longest candidate that is not the question.
                + "  var best='';"
                + "  function consider(t){"
                + "    if(!t||!hasSongs(t)||isQuestion(t)){return;}"
                + "    if(t.length>best.length){best=t;}"
                + "  }"
                // Pass 0: the page's own receive-message hook.
                + "  var recv=document.querySelectorAll("
                + "    '[data-testid=\\\"receive_message\\\"],[data-testid*=\\\"receive\\\"],"
                + "     [data-role=\\\"assistant\\\"],[data-message-author-role=\\\"assistant\\\"]');"
                + "  for(var r=0;r<recv.length;r++){consider(txt(recv[r]));}"
                // Pass 1: markdown / message containers.
                + "  var nodes=document.querySelectorAll("
                + "    '[class*=\\\"markdown\\\"],[class*=\\\"message-content\\\"],"
                + "     [class*=\\\"chat-item\\\"],[data-testid*=\\\"message\\\"]');"
                + "  for(var i=0;i<nodes.length;i++){consider(txt(nodes[i]));}"
                + "  if(best){return best;}"
                // Pass 2: whole page - the smallest element that carries a real songs array. This
                // survives any class-name change by the site.
                + "  var all=document.querySelectorAll('div,section,article,main,pre,code');"
                + "  var cand='';var candLen=1e9;"
                + "  for(var k=0;k<all.length;k++){"
                + "    var tk=txt(all[k]);"
                + "    if(tk.length<20||tk.length>30000){continue;}"
                + "    if(!hasSongs(tk)||isQuestion(tk)){continue;}"
                + "    if(tk.length<candLen){cand=tk;candLen=tk.length;}"
                + "  }"
                + "  return cand;"
                + "}"
                + "function streaming(){"
                + "  return document.querySelector("
                + "    'button[aria-label*=\\\"停止\\\"],button[aria-label*=\\\"stop\\\"]')!==null;"
                + "}";
    }

    // ---------------------------------------------------------------------------
    // Page state
    // ---------------------------------------------------------------------------

    /**
     * Reports readiness. Distinguishes "composer present" from "login wall", which the caller
     * needs in order to give the right message instead of waiting out a timeout.
     */
    static String state() {
        return prelude() + "try{"
                + "var ed=document.querySelector('.ProseMirror[contenteditable=\\\"true\\\"]')"
                + "  ||document.querySelector('[contenteditable=\\\"true\\\"]');"
                + "var body=(document.body&&document.body.innerText)||'';"
                + "var login=body.indexOf('扫码登录')>=0||body.indexOf('手机号登录')>=0"
                + "  ||body.indexOf('验证码登录')>=0;"
                + "return JSON.stringify({url:location.pathname,"
                + "  editor:!!ed,login:!!login,textLen:body.length});"
                + "}catch(e){return '{\"error\":'+json(e.message)+'}';}})()";
    }

    // ---------------------------------------------------------------------------
    // Music conversation: reuse, or create one and keep its title
    // ---------------------------------------------------------------------------

    /**
     * Clicks the sidebar entry whose title contains "音乐".
     *
     * @return {@code found} when a matching conversation was opened, {@code none} otherwise
     */
    static String findMusicConversation() {
        return prelude() + "try{"
                // Sidebar rows: conversations plus a few navigation entries that live in the
                // same list ("新对话", "新工作任务", "更多", section headers).
                + "var items=[].slice.call(document.querySelectorAll("
                + "  '[class*=\\\"sidebar_nav_item\\\"],[class*=\\\"conversation\\\"],"
                + "   [class*=\\\"chat-item-title\\\"],a[href*=\\\"/chat/\\\"]'));"
                + "var needles=['音乐推荐','音乐','music'];"
                + "for(var i=0;i<items.length;i++){"
                + "  var raw=txt(items[i]);"
                + "  if(!raw){continue;}"
                + "  var t=raw.replace(/\\s+/g,'');"
                // Only skip the navigation affordances themselves. A conversation title that
                // merely STARTS with 音乐 (e.g. "音乐推荐") is exactly what we are looking for;
                // the previous rule skipped those and created a new thread every single run.
                + "  if(t.indexOf('新对话')===0||t.indexOf('新工作任务')===0"
                + "    ||t==='更多'||t.indexOf('置顶')===0||t==='项目'){continue;}"
                + "  for(var k=0;k<needles.length;k++){"
                + "    if(t.toLowerCase().indexOf(needles[k].toLowerCase())>=0){"
                + "      items[i].click();"
                + "      return 'found:'+t.slice(0,24);"
                + "    }"
                + "  }"
                + "}"
                + "return 'none';"
                + "}catch(e){return 'error:'+e.message;}})()";
    }

    /** Clicks 新对话, used only when no music conversation exists yet. */
    static String newConversation() {
        return prelude() + "try{"
                + "var items=[].slice.call(document.querySelectorAll("
                + "  '[class*=\\\"sidebar_nav_item\\\"]'));"
                + "for(var i=0;i<items.length;i++){"
                + "  var t=txt(items[i]).replace(/\\s+/g,'');"
                + "  if(t.indexOf('新对话')===0){items[i].click();return 'ok';}"
                + "}"
                + "return 'not-found';"
                + "}catch(e){return 'error:'+e.message;}})()";
    }

    /**
     * Renames the currently open conversation from the sidebar's own menu ("重命名" -> input),
     * so the next run can find it again without relying on what the model decided to title it.
     *
     * @return a status token; {@code no-menu} / {@code no-rename} mean the caller should fall back
     *         to the title the model generated.
     */
    static String renameConversation(String title) {
        return prelude() + "try{"
                + "var target=" + json(title) + ";"
                + "var rows=[].slice.call(document.querySelectorAll("
                + "  '[class*=\\\"sidebar_nav_item\\\"],[class*=\\\"conversation\\\"]'));"
                + "var row=null;"
                + "for(var i=rows.length-1;i>=0;i--){"
                + "  var t=txt(rows[i]);"
                + "  if(!t||t.indexOf('新对话')>=0){continue;}"
                + "  row=rows[i];break;"
                + "}"
                + "if(!row){return 'no-row';}"
                + "var more=row.querySelector('button[aria-label*=\\\"更多\\\"],"
                + "  button[aria-label*=\\\"more\\\"],[class*=\\\"more\\\"]');"
                + "if(!more){return 'no-menu';}"
                + "more.click();"
                + "return 'menu-opened';"
                + "}catch(e){return 'error:'+e.message;}})()";
    }

    /** Second half of the rename: pick 重命名 in the opened menu and type the title. */
    static String finishRename(String title) {
        return prelude() + "try{"
                + "var target=" + json(title) + ";"
                + "var items=[].slice.call(document.querySelectorAll("
                + "  '[role=\\\"menuitem\\\"],button,div[class*=\\\"menu\\\"]'));"
                + "var clicked=false;"
                + "for(var i=0;i<items.length;i++){"
                + "  var t=txt(items[i]);"
                + "  if(t==='重命名'||t.indexOf('重命名')===0){items[i].click();clicked=true;break;}"
                + "}"
                + "if(!clicked){return 'no-rename';}"
                + "setTimeout(function(){"
                + "  var input=document.querySelector('input[class*=\\\"input\\\"],input[type=text],"
                + "    [contenteditable=\\\"true\\\"]:not(.ProseMirror)');"
                + "  if(!input){return;}"
                + "  input.focus();"
                + "  try{document.execCommand('selectAll');}catch(e){}"
                + "  try{document.execCommand('insertText',false,target);}catch(e){input.value=target;}"
                + "  ['input','change','keyup'].forEach(function(n){"
                + "    input.dispatchEvent(new Event(n,{bubbles:true}));"
                + "  });"
                + "  input.dispatchEvent(new KeyboardEvent('keydown',"
                + "    {key:'Enter',keyCode:13,bubbles:true}));"
                + "},600);"
                + "return 'renaming';"
                + "}catch(e){return 'error:'+e.message;}})()";
    }

    // ---------------------------------------------------------------------------
    // Composer
    // ---------------------------------------------------------------------------

    /** Types {@code prompt} into the composer. Returns a status token. */
    static String fillInput(String prompt) {
        return prelude() + "try{"
                + "var text=" + json(prompt) + ";"
                + "var ed=document.querySelector('.ProseMirror[contenteditable=\\\"true\\\"]')"
                + "  ||document.querySelector('[contenteditable=\\\"true\\\"]');"
                + "if(!ed){return 'no-editor';}"
                + "ed.focus();"
                + "try{"
                + "  var dt=new DataTransfer();dt.setData('text/plain',text);"
                + "  ed.dispatchEvent(new InputEvent('beforeinput',{inputType:'insertText',"
                + "    data:text,bubbles:true,cancelable:true,composed:true,dataTransfer:dt}));"
                + "}catch(e0){}"
                + "if((ed.innerText||'').trim().length<3){"
                + "  try{document.execCommand('insertText',false,text);}catch(e1){}"
                + "}"
                + "if((ed.innerText||'').trim().length<3){"
                + "  ed.innerText=text;"
                + "  ed.dispatchEvent(new InputEvent('input',{bubbles:true,composed:true}));"
                + "}"
                + "return (ed.innerText||'').trim().length>0?'ok':'empty';"
                + "}catch(e){return 'error:'+e.message;}})()";
    }

    /** Presses the composer's send button, or Enter as a fallback. */
    static String send() {
        return prelude() + "try{"
                + "var ed=document.querySelector('.ProseMirror[contenteditable=\\\"true\\\"]');"
                + "if(!ed){return 'no-editor';}"
                + "var box=ed;"
                + "for(var up=0;up<8&&box;up++){"
                + "  box=box.parentElement;"
                + "  if(!box){break;}"
                + "  var btns=[].slice.call(box.querySelectorAll('button'));"
                + "  for(var i=btns.length-1;i>=0;i--){"
                + "    var b=btns[i];"
                + "    var aria=b.getAttribute('aria-label')||'';"
                + "    var cls=(b.className||'').toString();"
                + "    if(b.disabled||b.getAttribute('aria-disabled')==='true'){continue;}"
                + "    if(aria.indexOf('发送')>=0||cls.indexOf('send')>=0){b.click();return 'ok';}"
                + "  }"
                + "}"
                + "ed.focus();"
                + "var opts={key:'Enter',code:'Enter',keyCode:13,which:13,bubbles:true,"
                + "cancelable:true,composed:true};"
                + "['keydown','keypress','keyup'].forEach(function(n){"
                + "  ed.dispatchEvent(new KeyboardEvent(n,opts));"
                + "});"
                + "return 'enter';"
                + "}catch(e){return 'error:'+e.message;}})()";
    }

    // ---------------------------------------------------------------------------
    // Answer
    // ---------------------------------------------------------------------------

    /**
     * One poll: the candidate answer, whether it is complete, and how long the page has been
     * quiet. {@code complete} is true only when the text ends with the closing {@code }]} and no
     * stop button is present - which is exactly the condition the caller must wait for.
     */
    static String pollAnswer() {
        return prelude() + "try{"
                + "var t=answerText();"
                // Safety net: the longest songs-bearing text anywhere in the document. If the
                // structured candidate is shorter than this, the body lives in a node the
                // selectors missed, and the longer text is the better answer.
                + "var pageBest='';"
                + "var all=document.querySelectorAll('div,section,article,main,pre,code');"
                + "for(var k=0;k<all.length;k++){"
                + "  var tk=txt(all[k]);"
                + "  if(tk.length<=pageBest.length||tk.length>40000){continue;}"
                + "  if(!hasSongs(tk)||isQuestion(tk)){continue;}"
                + "  pageBest=tk;"
                + "}"
                + "if(pageBest.length>t.length){t=pageBest;}"
                + "var body=(document.body&&document.body.innerText)||'';"
                + "var stop=streaming();"
                + "var json=balanced(t);"
                + "return JSON.stringify({text:t,len:t.length,"
                + "  streaming:stop,json:json,"
                // finished = a complete songs array exists. The stop button is only a hint: it
                // disappears mid-answer, and the text often carries trailing layout noise.
                + "  complete:(json.length>0),hasJson:(json.length>0),"
                + "  thinking:body.indexOf('正在思考')>=0,bodyLen:body.length});"
                + "}catch(e){return '{\"text\":\"\",\"len\":0,\"complete\":false,"
                + "\"streaming\":false,\"error\":'+json(e.message)+'}';}})()";
    }
}
