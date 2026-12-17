package com.forcemind.chatgpt.profiles;

import android.app.Activity;
import android.webkit.WebView;
import android.widget.Toast;
import java.net.URI;
import java.util.function.Consumer;
import org.json.JSONObject;

/** Only stable identifiers survive a transfer. No credentials, signed URLs or message text. */
final class AssetOrigin {
    final String conversationId,answerId;
    static boolean valid(String id){return id!=null&&id.matches("[A-Za-z0-9_-]{1,128}");}

    AssetOrigin(String conversation,String answer){
        if(!valid(conversation)||answer==null||(!answer.isEmpty()&&!valid(answer)))throw new IllegalArgumentException("来源无效");
        conversationId=conversation;
        answerId=answer;
    }

    private static String conversation(String url){
        if(!NavigationPolicy.chat(url)||url.contains("temporary-chat=true"))return "";
        String path=URI.create(url).getRawPath();
        if(!path.matches("/(?:g/[^/]+/)?c/[A-Za-z0-9_-]{1,128}/?"))return "";
        return path.substring(path.lastIndexOf("/c/")+3).replace("/","");
    }

    static final class Hint {
        final String url,answer,name,link;
        final long at=android.os.SystemClock.elapsedRealtime();
        Hint(String url,JSONObject message){
            this.url=url;
            answer=message.optString("answer");
            name=message.optString("name");
            link=message.optString("link");
        }
        AssetOrigin match(String current,String filename,String target){
            String chat=conversation(current);
            if(chat.isEmpty()||!url.equals(current)||android.os.SystemClock.elapsedRealtime()-at>15000)return null;
            boolean exact=!link.isEmpty()&&link.length()<=8192&&link.equals(target);
            boolean same=!name.isEmpty()&&name.length()<=225&&name.equals(filename);
            return valid(answer)&&(exact||same)?new AssetOrigin(chat,answer):null;
        }
    }
    static void open(Activity activity,String accountId,String conversationId,String answerId){
        try {
            if(!valid(conversationId))throw new IllegalArgumentException();
            String address="https://chatgpt.com/c/"+conversationId;
            new StateStore(activity.getFilesDir()).update(state->{
                WorkspaceState.Account account=state.find(accountId);
                for(WorkspaceState.Tab tab:account.tabs)if(address.equals(tab.url)){account.activeTab=tab.id;return;}
                state.addTab(account).url=address;
            });
            EnvironmentLauncher.open(activity,accountId);
            activity.finish();
        }catch(Exception unavailable){Toast.makeText(activity,"无法打开来源会话，请检查账号或标签页数量",Toast.LENGTH_LONG).show();}
    }

    static void install(WebView web,String url){
        if(conversation(url).isEmpty()||!url.equals(web.getUrl()))return;
        web.evaluateJavascript(INSTALL,null);
    }
    static void capture(WebView web,String target,String name,Consumer<AssetOrigin> done){
        String url=web.getUrl();
        if(conversation(url).isEmpty()){done.accept(null);return;}
        web.evaluateJavascript("window.__studioTakeAssetHint?.() || null",raw->{
            AssetOrigin value=null;
            try{if(url.equals(web.getUrl())&&raw!=null&&raw.length()<10000)value=new Hint(url,new JSONObject(raw)).match(url,name,target);}
            catch(Exception ignored){/* The file remains unclassified. */}
            done.accept(value);
        });
    }
    private static final String INSTALL="(()=>{if(window.__studioTakeAssetHint)return;function assetHint(event){\n    if(!event.isTrusted || !(event.target instanceof Element))return null;\n    const node=event.target, a=node.closest('a'), img=node.closest('img');\n    const candidates=node.closest('article,[data-testid^=\"conversation-turn-\"]')?.querySelectorAll('[data-message-author-role=\"assistant\"][data-message-id]');\n    const message=node.closest('[data-message-author-role=\"assistant\"][data-message-id]')||(candidates?.length===1?candidates[0]:null);\n    const answer=message?.getAttribute('data-message-id');\n    if(!answer||!/^[a-zA-Z0-9_-]{1,128}$/.test(answer))return null;\n    let name=a?.download||'';\n    if(!name&&a?.protocol==='sandbox:'){try{name=decodeURIComponent(a.pathname.split('/').pop())}catch(_){return null}}\n    if(!name&&a)name=a.textContent.trim();\n    if(!/^[^\\\\/\\r\\n]{1,210}\\.[a-zA-Z0-9]{1,12}$/.test(name))name='';\n    const href=a?.href||img?.currentSrc||'';\n    const link=href.startsWith('https://')&&href.length<=8192?href:'';\n    return link||name?{answer,name,link}:null;\n  };let last;addEventListener('click',e=>{last=null;if(!e.isTrusted||document.querySelector('[data-testid=\"temporary-chat-on\"],[data-testid=\"temporary-chat-badge\"],[data-is-temporary-chat=\"true\"]'))return;const hint=assetHint(e);if(hint)last={hint,at:performance.now(),url:location.href}},true);window.__studioTakeAssetHint=()=>{const x=last;last=null;return x&&x.url===location.href&&performance.now()-x.at<15000?x.hint:null}})()";
}
