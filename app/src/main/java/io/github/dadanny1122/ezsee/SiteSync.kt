package io.github.dadanny1122.ezsee

/**
 * 一鍵同步用的網頁讀取腳本（實驗功能）。
 * 只讀你登入後自己看得到的側邊欄／最近項目清單，不讀對話內容，也不存密碼。
 * 網站改版時這裡的選擇器可能要跟著改。
 */
object SiteSync {

    fun startUrl(kind: OfficialApps.LinkKind) = when (kind) {
        OfficialApps.LinkKind.CLAUDE -> "https://claude.ai/recents"
        OfficialApps.LinkKind.GEMINI -> "https://gemini.google.com/app"
    }

    /** 未登入時直接打開的登入頁（登入後回到對話清單頁）。帳密由使用者自己在網站上輸入。 */
    fun loginUrl(kind: OfficialApps.LinkKind) = when (kind) {
        OfficialApps.LinkKind.CLAUDE -> "https://claude.ai/login?returnTo=%2Frecents"
        OfficialApps.LinkKind.GEMINI ->
            "https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fgemini.google.com%2Fapp"
    }

    /** 回傳 JSON 字串：{"login":Boolean,"links":[{"url":..,"title":..}]} */
    fun script(kind: OfficialApps.LinkKind) = when (kind) {
        OfficialApps.LinkKind.CLAUDE -> CLAUDE_JS
        OfficialApps.LinkKind.GEMINI -> GEMINI_JS
    }

    private const val CLAUDE_JS = """
(function(){
  if (location.host !== 'claude.ai' || /^\/(login|signup|magic-link)/.test(location.pathname))
    return JSON.stringify({login:true,links:[]});
  var skip=/^(對話|Chat|Conversation|已分享|Shared|選取|Select)$/i;
  var date=/^(\d+\s*(秒|分鐘|小時|天|週|個月|年)前|前天|昨天|今天|\d{1,2}月\d{1,2}日|\d{4}年\d{1,2}月\d{1,2}日|.*\bago|yesterday|today|[A-Z][a-z]{2} \d{1,2}(, \d{4})?)$/i;
  var seen={}, out=[];
  document.querySelectorAll('a[href]').forEach(function(a){
    var m=(a.getAttribute('href')||'').match(/^(?:https:\/\/claude\.ai)?\/(chat|project)\/([A-Za-z0-9_-]+)/);
    if(!m) return;
    var url='https://claude.ai/'+m[1]+'/'+m[2];
    var t=(a.innerText||'').trim(), e=a;
    for(var i=0;i<5&&!t&&e;i++){ e=e.parentElement; t=((e&&e.innerText)||'').trim(); }
    var line=t.split('\n').map(function(s){return s.trim();}).filter(function(s){return s&&!skip.test(s)&&!date.test(s);})[0]||'';
    if(seen[url]){ if(!seen[url].title&&line) seen[url].title=line; return; }
    seen[url]={url:url,title:line}; out.push(seen[url]);
  });
  return JSON.stringify({login:false,links:out});
})()
"""

    private const val GEMINI_JS = """
(function(){
  if (location.host !== 'gemini.google.com') return JSON.stringify({login:true,links:[]});
  var items=document.querySelectorAll('[data-test-id="conversation"]');
  if(!items.length){
    var b=Array.prototype.find.call(document.querySelectorAll('button'),function(b){return /主選單|Main menu/i.test(b.getAttribute('aria-label')||'');});
    if(b) b.click();
  }
  var signIn=Array.prototype.some.call(document.querySelectorAll('a[href]'),function(a){return /accounts\.google\.com\/(ServiceLogin|signin|v3\/signin)/.test(a.href);})
    || Array.prototype.some.call(document.querySelectorAll('a,button'),function(b){return /^(登入|Sign in)$/i.test((b.innerText||'').trim());});
  var seen={}, out=[];
  items.forEach(function(e){
    var a=e.querySelector('a'); var h=(a&&a.getAttribute('href'))||'';
    var m=h.match(/\/app\/([A-Za-z0-9]+)/); if(!m||seen[m[1]]) return; seen[m[1]]=1;
    out.push({url:'https://gemini.google.com/app/'+m[1],title:(a.innerText||'').trim()});
  });
  return JSON.stringify({login:signIn&&!out.length,links:out});
})()
"""
}
