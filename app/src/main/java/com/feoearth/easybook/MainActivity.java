package com.feoearth.easybook;

import android.app.Activity;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.os.PowerManager;
import android.webkit.*;
import android.net.Uri;
import android.view.*;
import org.json.JSONObject;
import org.json.JSONArray;
import androidx.webkit.*;
import java.util.Collections;
import java.util.Map;
import java.util.HashMap;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public class MainActivity extends Activity {
    private WebView web;
    private LaunchAnimation launchAnimation;
    public com.feoearth.easybook.glass.NativeGlassMenu nativeGlass;
    private BroadcastReceiver glassPowerReceiver;
    private long glassGeneration=-1;
    private android.widget.FrameLayout safeArea;
    private AgentBrowserClient agentBrowser;
    private android.net.ConnectivityManager connectivity;
    private android.net.ConnectivityManager.NetworkCallback networkCallback;
    private String networkSignature="";
    private volatile boolean ready;
    private volatile boolean updateUiReady;
    private volatile boolean destroyed;
    private volatile long documentGeneration;
    private NoteRepository repository;
    private SecurityManager security;
    private NativeAccount nativeAccount;
    private NativeServerController nativeServers;
    private volatile boolean serverSwitching;
    private LocalAiModels localAiModels;
    private LocalAiRuntime localAiRuntime;
    private LocalAiEngine localAiEngine;
    private AppUpdateManager appUpdater;
    private WebOtaManager webOta;
    private static final ExecutorService syncIo=Executors.newSingleThreadExecutor();
    private String pendingExport;
    private String attachmentSpace,attachmentNote,attachmentExportName;private long attachmentGeneration;private File attachmentExport;private boolean aiPickerOpen,aiSpeechOpen;
    private String aiSearchToken;
    private long aiSearchGeneration;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService dockIo = Executors.newSingleThreadExecutor();
    private final ExecutorService vmIo = Executors.newSingleThreadExecutor();
    private static String operationErrorCode(Exception e){
        if(e instanceof NativeAccount.HttpFailure){
            String code=((NativeAccount.HttpFailure)e).code;
            if(code.matches("mcp_[a-z_]{1,48}"))return code;
        }
        if(e instanceof WebOtaManager.OtaException)return ((WebOtaManager.OtaException)e).code;
        if(e instanceof NativeServerController.Failure)return "SERVER_FAILED";
        if(e instanceof CredentialVault.KeyUnavailable)return "CREDENTIAL_UNAVAILABLE";
        if(e instanceof android.database.sqlite.SQLiteFullException)return "STORAGE_FULL";
        if(e instanceof android.database.sqlite.SQLiteDatabaseLockedException)return "STORAGE_BUSY";
        if(e instanceof android.database.sqlite.SQLiteReadOnlyDatabaseException)return "STORAGE_READ_ONLY";
        return "OPERATION_FAILED";
    }
    private static String operationErrorMessage(Exception e){
        if(e instanceof WebOtaManager.OtaException||e instanceof NativeServerController.Failure)return e.getMessage();
        if(e instanceof NativeAccount.HttpFailure)return NativeAccount.failureMessage(e);
        switch(operationErrorCode(e)){
            case "STORAGE_FULL":return "本机存储空间不足，请释放空间后重试";
            case "STORAGE_BUSY":return "本机数据库暂时被占用，请稍后重试";
            case "STORAGE_READ_ONLY":return "本机数据库当前只读，无法保存移动操作";
            default:return "操作未完成，数据已保留；可重试或导出备份";
        }
    }
    void accountChanged(){runOnUiThread(()->{if(!destroyed&&!serverSwitching&&repository.isActiveProfile()&&ready&&web!=null&&LOCAL.equals(web.getUrl()))web.evaluateJavascript("window.easybookAccountChanged&&window.easybookAccountChanged()",null);});}
    private static final String LOCAL = "https://appassets.androidplatform.net/index.html";
    private void updateDockPowerMode() {
        if(nativeGlass==null||destroyed||!ready||!LOCAL.equals(web.getUrl()))return;
        boolean saving=getSystemService(PowerManager.class).isPowerSaveMode();
        web.evaluateJavascript("window.easybookSetDockPowerSaveMode?.("+saving+")",null);
    }
    private boolean systemDark() { return AppAppearance.systemDark(getResources().getConfiguration()); }
    boolean agentBrowserDark() { return darkAppearance(); }
    private boolean darkAppearance() { return AppAppearance.dark(AppAppearance.mode(this), systemDark()); }
    private String appearanceBootstrap() {
        String mode = AppAppearance.mode(this);
        boolean darkSystem = systemDark();
        String effective = AppAppearance.dark(mode, darkSystem) ? "dark" : "light";
        return "window.EasybookAppearance={mode:'"+mode+"',systemDark:"+darkSystem+"};"
            +"document.documentElement.dataset.theme='"+effective+"';"
            +"document.documentElement.style.colorScheme='"+effective+"';";
    }
    private void refreshAppearance(boolean darkSystem) {
        boolean dark = AppAppearance.dark(AppAppearance.mode(this), darkSystem);
        int color = AppAppearance.windowColor(dark);
        if(security!=null)security.setDark(dark);
        getWindow().setBackgroundDrawable(new ColorDrawable(color));
        AppAppearance.applyWindow(getWindow(), dark, color);
        if(safeArea!=null)safeArea.setBackgroundColor(color);
        if(web!=null){
            web.setBackgroundColor(color);
            web.evaluateJavascript("if(window.EasybookAppearance){window.EasybookAppearance.systemDark="+darkSystem+";window.easybookApplySystemAppearance?.()}", null);
        }
        if(nativeGlass!=null)nativeGlass.refreshBackdrop();
    }
    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        refreshAppearance(AppAppearance.systemDark(configuration));
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        webOta=new WebOtaManager(this);
        localAiModels=new LocalAiModels(this);
        localAiRuntime=new LocalAiRuntime(this);
        localAiEngine=new LocalAiEngine(localAiRuntime);
        repository=NoteRepository.get(this);nativeServers=new NativeServerController(this);SyncPolicy.initialize(this);
        nativeAccount=new NativeAccount(this,repository,io);nativeAccount.handle(getIntent());
        security=new SecurityManager(this,repository,io);
        appUpdater=new AppUpdateManager(this,event->runOnUiThread(()->{
            if(!destroyed&&ready&&web!=null&&LOCAL.equals(web.getUrl()))
                web.evaluateJavascript("window.easybookUpdateProgress&&window.easybookUpdateProgress("+event.toString()+")",null);
        }));
        connectivity=(android.net.ConnectivityManager)getSystemService(CONNECTIVITY_SERVICE);
        networkCallback=new android.net.ConnectivityManager.NetworkCallback(){
            private void changed(android.net.NetworkCapabilities c){String signature=c==null?"offline":c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)+":"+c.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI)+":"+c.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED);runOnUiThread(()->{if(signature.equals(networkSignature))return;networkSignature=signature;if(ready&&!destroyed&&web!=null&&LOCAL.equals(web.getUrl()))web.evaluateJavascript("window.easybookNetworkChanged&&window.easybookNetworkChanged()",null);});}
            @Override public void onCapabilitiesChanged(android.net.Network n,android.net.NetworkCapabilities c){changed(c);}
            @Override public void onLost(android.net.Network n){changed(null);}
        };connectivity.registerDefaultNetworkCallback(networkCallback);
        boolean dark = darkAppearance();
        if(security!=null)security.setDark(dark);
        int color = AppAppearance.windowColor(dark);
        getWindow().setBackgroundDrawable(new ColorDrawable(color));
        AppAppearance.applyWindow(getWindow(), dark, color);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (android.os.Build.VERSION.SDK_INT >= 30) getWindow().setDecorFitsSystemWindows(false);
        web = new WebView(this); web.setBackgroundColor(color); AppAppearance.usePageColors(web);
        web.setTag("notes-webview");web.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        // Insets belong to the container: WebView padding does not reliably constrain
        // CSS position:fixed controls to the Android safe area.
        safeArea = new android.widget.FrameLayout(this);
        safeArea.setBackgroundColor(color);
        if(BuildConfig.NATIVE_GLASS_PROTOTYPE && android.os.Build.VERSION.SDK_INT>=33){
            nativeGlass=new com.feoearth.easybook.glass.NativeGlassMenu(this,safeArea,web,()->!destroyed && ready && glassGeneration==documentGeneration && LOCAL.equals(web.getUrl()));
            web.setLayerType(View.LAYER_TYPE_HARDWARE,null);
            web.setOnScrollChangeListener((v,x,y,oldX,oldY)->nativeGlass.refreshBackdrop());
            nativeGlass.backdrop.addView(web,new android.widget.FrameLayout.LayoutParams(-1,-1));
            safeArea.addView(nativeGlass.backdrop,new android.widget.FrameLayout.LayoutParams(-1,-1));
            // The WebView's measured bounds include the safe-area and IME padding.
            web.addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob)->{
                if(l!=ol||t!=ot||r!=or||b!=ob)nativeGlass.onBoundsChanged();
            });
            glassPowerReceiver=new BroadcastReceiver(){
                @Override public void onReceive(Context context,Intent intent){updateDockPowerMode();}
            };
            registerReceiver(glassPowerReceiver,new IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),Context.RECEIVER_NOT_EXPORTED);
        }else safeArea.addView(web, new android.widget.FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (android.os.Build.VERSION.SDK_INT >= 30) safeArea.setOnApplyWindowInsetsListener((v, insets) -> {
            android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            web.evaluateJavascript("window.setKeyboardVisible && window.setKeyboardVisible(" + insets.isVisible(WindowInsets.Type.ime()) + ")", null);
            return WindowInsets.CONSUMED;
        });
        setContentView(safeArea);
        safeArea.requestApplyInsets();
        WebSettings s = web.getSettings();
        s.setSupportZoom(false);
        web.setWebChromeClient(new WebChromeClient(){
            @Override public android.graphics.Bitmap getDefaultVideoPoster(){return android.graphics.Bitmap.createBitmap(1,1,android.graphics.Bitmap.Config.ARGB_8888);}
            @Override public void onShowCustomView(View view,CustomViewCallback callback){
                if(videoFullscreen!=null||!LOCAL.equals(web.getUrl())){callback.onCustomViewHidden();return;}
                videoFullscreen=view;videoFullscreenCallback=callback;videoSystemUi=getWindow().getDecorView().getSystemUiVisibility();videoOrientation=getRequestedOrientation();
                videoFullscreen.setBackgroundColor(android.graphics.Color.BLACK);
                ((ViewGroup)getWindow().getDecorView()).addView(view,new android.widget.FrameLayout.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT,android.view.ViewGroup.LayoutParams.MATCH_PARENT));
                getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN|View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY|View.SYSTEM_UI_FLAG_LAYOUT_STABLE|View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN|View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
                setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            }
            @Override public void onHideCustomView(){hideVideoFullscreen();}
            @Override public boolean onConsoleMessage(ConsoleMessage message){
                if(message.messageLevel()==ConsoleMessage.MessageLevel.ERROR)android.util.Log.e("NativeGlassProbe",message.message()+" at "+message.lineNumber());
                return false;
            }
        });
        s.setJavaScriptEnabled(true); s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false); s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);s.setAllowUniversalAccessFromFileURLs(false);s.setJavaScriptCanOpenWindowsAutomatically(false);s.setSupportMultipleWindows(false);s.setSaveFormData(false);
        android.webkit.CookieManager.getInstance().setAcceptCookie(false);android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(web,false);
        WebView.setWebContentsDebuggingEnabled(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setMediaPlaybackRequiresUserGesture(true);
        if(!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)){
            android.widget.TextView message=new android.widget.TextView(this);
            message.setText("请先更新 Android System WebView，再打开 Easybook。旧笔记不会被删除。");message.setPadding(30,100,30,30);setContentView(message);return;
        }
        WebViewCompat.addWebMessageListener(web,"EasybookNative",Collections.singleton("https://appassets.androidplatform.net"),(view,message,origin,isMainFrame,reply)->{
            if(!isMainFrame||!("https".equals(origin.getScheme())&&"appassets.androidplatform.net".equals(origin.getHost())&&(origin.getPort()==-1||origin.getPort()==443))||!LOCAL.equals(web.getUrl()))return;
            String text=message.getData();
            if(text==null||text.length()>16*1024*1024)return;
            try{JSONObject envelope=new JSONObject(text);String requestId=envelope.getString("id"),method=envelope.getString("method");JSONObject args=envelope.optJSONObject("args");if(args==null)args=new JSONObject();final JSONObject input=args;final long generation=documentGeneration;
                if(!requestId.matches("[a-zA-Z0-9-]{1,80}"))return;
                if(method.startsWith("browser.")){
                    runOnUiThread(()->handleAgentBrowser(method,input,generation,requestId,reply));
                    return;
                }
                Runnable operation=()->{try{if(destroyed||serverSwitching||generation!=documentGeneration)throw new SecurityException();repository.assertActiveProfile();security.authorize(method,input,generation);JSONObject output=dispatch(method,input,generation);respond(reply,generation,new JSONObject().put("id",requestId).put("ok",true).put("result",output));}catch(Exception e){try{respond(reply,generation,new JSONObject().put("id",requestId).put("ok",false).put("error",operationErrorMessage(e)).put("code",operationErrorCode(e)));}catch(Exception ignored){}}};
                // Floating control updates must stay ordered without waiting for storage or update checks.
                if(method.startsWith("sandbox.vm."))vmIo.execute(operation);
                else if(method.equals("ui.glass.dock")||method.equals("ui.glass.chrome"))dockIo.execute(operation);
                else if(method.equals("sync")||method.equals("attachment.get")||method.equals("attachment.open")||method.equals("attachment.share")||method.equals("attachment.export"))syncIo.execute(operation);else io.execute(operation);
            }catch(Exception ignored){}
        });
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if(!repository.isActiveProfile())return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
                if(!repository.profile().httpKeyOnly&&!r.isForMainFrame()&&"GET".equals(r.getMethod())&&"https".equals(u.getScheme())&&"challenges.cloudflare.com".equals(u.getHost())&&(u.getPort()==-1||u.getPort()==443)&&u.getUserInfo()==null)return null;
                if(!r.isForMainFrame()&&"GET".equals(r.getMethod())&&
                    ("https://raw.githubusercontent.com/FeoEarth/easybook/main/THIRD_PARTY_NOTICES.md".equals(u.toString())||
                     "https://raw.githubusercontent.com/FeoEarth/easybook/main/THIRD_PARTY_LICENSES.md".equals(u.toString())))return null;
                if ("https://appassets.androidplatform.net/agent-sandbox-client.mjs".equals(u.toString())&&"GET".equals(r.getMethod())){
                    try{
                        Map<String,String> headers=new HashMap<>();
                        headers.put("X-Content-Type-Options","nosniff");
                        headers.put("Cache-Control","no-store");
                        return new WebResourceResponse("application/javascript","UTF-8",200,"OK",headers,getAssets().open("agent-sandbox-client.mjs"));
                    }catch(IOException error){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
                }
                // Run generated code on a dedicated synthetic HTTPS origin, never
                // on appassets, where the Easybook IndexedDB and origin-bound bridge live.
                if("GET".equals(r.getMethod())&&"https".equals(u.getScheme())&&u.getHost()!=null&&u.getHost().matches("[a-f0-9]{32}\\.agent-sandbox\\.easybook\\.invalid")
                    &&(u.getPort()==-1||u.getPort()==443)&&u.getUserInfo()==null&&u.getQuery()==null&&u.getFragment()==null){
                    if(!AgentSandboxNetwork.enabled(MainActivity.this))return new WebResourceResponse("text/plain","UTF-8",403,"Disabled",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
                    String name,mime,csp;
                    switch(u.getPath()){
                        case "/runner.html":
                            name="agent-sandbox-frame.html";mime="text/html";
                            csp="default-src 'none'; script-src 'self'; worker-src 'self'; connect-src 'none'; base-uri 'none'; form-action 'none'";break;
                        case "/frame.js":
                            name="agent-sandbox-frame.js";mime="application/javascript";
                            csp="default-src 'none'; script-src 'self'; connect-src 'none'";break;
                        case "/worker.js":
                            name="agent-sandbox-worker.js";mime="application/javascript";
                            csp="default-src 'none'; script-src 'unsafe-eval'; connect-src 'none'";break;
                        default:
                            return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));
                    }
                    try{
                        Map<String,String> headers=new HashMap<>();
                        headers.put("X-Content-Type-Options","nosniff");
                        headers.put("Cache-Control","no-store");
                        headers.put("Content-Security-Policy",csp);
                        return new WebResourceResponse(mime,"UTF-8",200,"OK",headers,getAssets().open(name));
                    }catch(IOException error){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
                }
                if ("https://appassets.androidplatform.net/editor.js".equals(u.toString())) {try{return new WebResourceResponse("application/javascript","UTF-8",new ByteArrayInputStream(readWebAsset("editor.js").getBytes(StandardCharsets.UTF_8)));}catch(IOException e){return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));}}
                if("https".equals(u.getScheme())&&"appassets.androidplatform.net".equals(u.getHost())&&u.getPath()!=null&&u.getPath().matches("/attachment/[a-f0-9]{64}")){
                    try{
                        String id=u.getLastPathSegment(),space=repository.activeSpace();requireAttachmentReference(space,id);
                        JSONObject meta=repository.row(space,"attachment",id);if(meta==null)throw new IOException();
                        String mime=meta.optString("mime","application/octet-stream");
                        if(mime.equals("application/octet-stream")){String name=meta.optString("name","").toLowerCase(java.util.Locale.ROOT);if(name.endsWith(".mp4")||name.endsWith(".m4v"))mime="video/mp4";else if(name.endsWith(".mov"))mime="video/quicktime";else if(name.endsWith(".webm"))mime="video/webm";}
                        if(!mime.matches("image/(png|jpeg|gif|webp)|application/pdf|text/plain|(audio|video)/[a-zA-Z0-9.+-]+"))mime="application/octet-stream";
                        File original=repository.attachments.file(space,id);if(!original.isFile())throw new IOException();if("1".equals(u.getQueryParameter("poster"))){if(!mime.startsWith("video/"))throw new IOException();return VideoPoster.response(MainActivity.this,original,space,id);}long length=original.length();
                        String range=null;for(Map.Entry<String,String> header:r.getRequestHeaders().entrySet())if(header.getKey().equalsIgnoreCase("Range"))range=header.getValue();
                        AttachmentRange bytes;try{bytes=AttachmentRange.parse(range,length);}catch(IOException invalid){Map<String,String> headers=new HashMap<>();headers.put("Content-Range","bytes */"+length);headers.put("Content-Length","0");headers.put("Cache-Control","no-store");return new WebResourceResponse("text/plain","UTF-8",416,"Range Not Satisfiable",headers,new ByteArrayInputStream(new byte[0]));}
                        // WebView seeks from byte zero itself. Keep the prefix available for
                        // that seek, then stop at the absolute requested end (not count).
                        InputStream stream=new FilterInputStream(new FileInputStream(original)){long remaining=bytes.end+1;
                            @Override public int read()throws IOException{if(remaining==0)return -1;int v=in.read();if(v>=0)remaining--;return v;}
                            @Override public int read(byte[] b,int off,int len)throws IOException{if(len==0)return 0;if(remaining==0)return -1;int n=in.read(b,off,(int)Math.min(len,remaining));if(n>0)remaining-=n;return n;}
                            @Override public long skip(long n)throws IOException{long skipped=in.skip(Math.min(Math.max(0,n),remaining));remaining-=skipped;return skipped;}
                            @Override public int available()throws IOException{return (int)Math.min(remaining,in.available());}
                        };
                        Map<String,String> headers=new HashMap<>();headers.put("Cache-Control","no-store");headers.put("Accept-Ranges","bytes");headers.put("Content-Length",Long.toString(bytes.count));headers.put("X-Content-Type-Options","nosniff");if(bytes.partial)headers.put("Content-Range","bytes "+bytes.start+"-"+bytes.end+"/"+length);
                        return new WebResourceResponse(mime,null,bytes.partial?206:200,bytes.partial?"Partial Content":"OK",headers,stream);
                    }catch(Exception e){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
                }
                if("https".equals(u.getScheme())&&"appassets.androidplatform.net".equals(u.getHost())&&u.getPath()!=null&&u.getPath().startsWith("/pdf/")&&!u.getPath().contains("..")&&u.getPath().matches("/pdf/[A-Za-z0-9_./-]+")){
                    String asset=u.getPath().substring(1),mime=asset.endsWith(".mjs")||asset.endsWith(".js")?"application/javascript":asset.endsWith(".css")?"text/css":asset.endsWith(".md")||asset.endsWith(".txt")?"text/plain":asset.endsWith(".wasm")?"application/wasm":asset.endsWith(".json")?"application/json":asset.endsWith(".svg")?"image/svg+xml":asset.endsWith(".ttf")?"font/ttf":"application/octet-stream";
                    try{return new WebResourceResponse(mime,null,200,"OK",Collections.singletonMap("X-Content-Type-Options","nosniff"),getAssets().open(asset));}catch(IOException error){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
                }
                if("https".equals(u.getScheme())&&"appassets.androidplatform.net".equals(u.getHost())&&("/native-glass/highlight-palette.js".equals(u.getPath())||"/native-glass/adaptive-toolbar.js".equals(u.getPath()))){
                    try{return new WebResourceResponse("application/javascript","UTF-8",200,"OK",Collections.singletonMap("X-Content-Type-Options","nosniff"),getAssets().open(u.getPath().substring(1)));}catch(IOException error){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",Collections.emptyMap(),new ByteArrayInputStream(new byte[0]));}
                }
                if (LOCAL.equals(u.toString())) {
                    try {
                        boolean legacy=false;
                        String html=readWebAsset("index.html");boolean glassAvailable=BuildConfig.NATIVE_GLASS_PROTOTYPE&&android.os.Build.VERSION.SDK_INT>=33;html=html.replace("<head>","<head><script>"+appearanceBootstrap()+"</script>");html=html.replace("</head>","<script>localStorage.setItem(\"easybook-fast-mode\",\""+getPreferences(MODE_PRIVATE).getBoolean("fastMode",false)+"\");window.EasybookNativeGlassFallback="+(!glassAvailable)+";</script></head>");if(!legacy)html=html.replace("connect-src 'self' https://easybook-sync.1902521952.workers.dev","connect-src 'self'");
                        html=html.replaceFirst("<script>",java.util.regex.Matcher.quoteReplacement("<script>"+(legacy?"window.EasybookRollbackMode=true;":"")+readAsset("native-api.js")+"</script><script>"));
                         html=html.replace("</body>",nativeUpdateScriptTags()+"</body>");
                        if(BuildConfig.NATIVE_GLASS_PROTOTYPE && android.os.Build.VERSION.SDK_INT>=33&&!getPreferences(MODE_PRIVATE).getBoolean("fastMode",false))html=html.replace("</body>","<script>"+readAsset("native-glass/dock-surface.js")+";"+readAsset("native-glass/toolbar-surface.js")+";"+readAsset("native-glass/format-surface.js")+";"+readAsset("native-glass/move-surface.js")+";"+readAsset("native-glass/sync-surface.js")+";"+readAsset("native-glass/chrome-surface.js")+";"+readAsset("native-glass/menu.js")+"</script></body>");
                        return new WebResourceResponse("text/html","UTF-8",200,"OK",Collections.singletonMap("Cache-Control","no-store"),new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
                    }
                    catch (IOException e) { return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0])); }
                }


                return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { Uri uri=r.getUrl();if(!r.isForMainFrame()&&"GET".equals(r.getMethod())&&AgentSandboxNetwork.enabled(MainActivity.this)
                &&uri.getHost()!=null&&uri.getHost().matches("[a-f0-9]{32}\\.agent-sandbox\\.easybook\\.invalid")&&"/runner.html".equals(uri.getPath()))return false;
                if(!repository.profile().httpKeyOnly&&!r.isForMainFrame()&&"GET".equals(r.getMethod())&&"https".equals(uri.getScheme())&&"challenges.cloudflare.com".equals(uri.getHost())&&(uri.getPort()==-1||uri.getPort()==443)&&uri.getUserInfo()==null)return false;return !r.isForMainFrame() || !LOCAL.equals(uri.toString()); }
            @Override public void onPageStarted(WebView v,String url,android.graphics.Bitmap icon){if(agentBrowser!=null)agentBrowser.close(false);if(localAiEngine!=null)localAiEngine.cancel();if(nativeAccount!=null)nativeAccount.cancelAiStream(null);ready=false;updateUiReady=false;documentGeneration++;if(nativeGlass!=null){nativeGlass.clearFormatFrame();nativeGlass.dismiss(true);}}
        });
        if (state == null && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            launchAnimation = new LaunchAnimation(this);
        }
        web.loadUrl(LOCAL);
    }
    private String readAsset(String name)throws IOException {try(InputStream in=getAssets().open(name);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] b=new byte[8192];int n;while((n=in.read(b))!=-1)out.write(b,0,n);return out.toString("UTF-8");}}
    private String readWebAsset(String name)throws IOException {String updated=webOta.read(name);return updated!=null?updated:readAsset(name);}
    private String readNativeUpdateScript()throws IOException {try(InputStream in=getResources().openRawResource(R.raw.native_update);ByteArrayOutputStream out=new ByteArrayOutputStream()){byte[] buffer=new byte[8192];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);return out.toString("UTF-8");}}
    private String nativeUpdateScriptTags()throws IOException {
        String bundled=readNativeUpdateScript(),updated;
        try{updated=webOta.read("native_update.js");}catch(IOException invalid){updated=null;}
        if(updated==null)return "<script>"+bundled+"</script>";
        // If the remote updater fails to parse or initialize, the APK fallback
        // remains available as a separate script, without any remote fetch.
        return "<script>"+updated+"</script><script>setTimeout(function(){if(!window.easybookUpdateUiReady){var entry=document.getElementById('appUpdateEntry');if(entry)entry.removeAttribute('data-native-updater-ready');var dialog=document.getElementById('appUpdateDialog');if(dialog)dialog.remove();"+bundled+"}},1800);</script>";
    }
    private void respond(JavaScriptReplyProxy reply,long generation,JSONObject value){runOnUiThread(()->{if(!destroyed&&(!serverSwitching||value.optJSONObject("result")!=null&&value.optJSONObject("result").optBoolean("serverChanged"))&&generation==documentGeneration&&LOCAL.equals(web.getUrl()))try{reply.postMessage(value.toString());}catch(IllegalStateException ignored){}});}
    private void handleAgentBrowser(String method,JSONObject args,long generation,String id,JavaScriptReplyProxy reply){
        try{
            if(destroyed||serverSwitching||generation!=documentGeneration||!LOCAL.equals(web.getUrl()))throw new SecurityException();
            repository.assertActiveProfile();
            security.authorize(method,args,generation);
            agentBrowserClient().call(method,args).whenComplete((value,error)->browserReply(reply,generation,id,value,error));
        }catch(Exception|LinkageError error){browserReply(reply,generation,id,null,error);}
    }
    AgentBrowserClient agentBrowserClient(){
        if(agentBrowser==null)agentBrowser=new AgentBrowserClient(this,(token,failed)->{
            if(!destroyed&&!serverSwitching&&LOCAL.equals(web.getUrl()))
                web.evaluateJavascript("window.easybookAgentBrowserStopped?.("+JSONObject.quote(token)+","+failed+")",null);
        });
        return agentBrowser;
    }
    private void browserReply(JavaScriptReplyProxy reply,long generation,String id,JSONObject value,Throwable error){
        try{
            JSONObject response=new JSONObject().put("id",id).put("ok",error==null);
            if(error==null)response.put("result",value);
            else if((error instanceof java.io.IOException||error instanceof IllegalStateException)&&error.getMessage()!=null)
                response.put("error",error.getMessage());
            else response.put("error",error instanceof IllegalArgumentException||error instanceof SecurityException?"浏览器操作无效":"本地浏览器暂不可用");
            respond(reply,generation,response);
        }catch(org.json.JSONException ignored){}
    }
    private String bounded(JSONObject args,String name,int max)throws Exception{if(!(args.get(name) instanceof String))throw new IllegalArgumentException();String s=args.getString(name);if(s.length()>max)throw new IllegalArgumentException("Value too large");return s;}
    private void openAppRelease(){runOnUiThread(()->{try{startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/FeoEarth/easybook/releases/latest")));}catch(ActivityNotFoundException e){notifyJs("无法打开下载页面");}});}
    private JSONObject serverSnapshot(JSONObject snapshot)throws Exception{
        String key=snapshot.optString("key",repository.activeSpace());
        return snapshot.put("server",repository.profile().toJSON()).put("localSpace",repository.profile().builtin?key:repository.profileId()+":"+key);
    }
    private JSONObject selectServer(String id,long generation)throws Exception{
        ServerProfiles.Profile target=ServerProfiles.get(this).profile(id);
        if(target.id.equals(repository.profileId()))return new JSONObject().put("selected",true).put("server",target.toJSON()).put("serverChanged",false);
        if(!target.verified)throw new NativeServerController.Failure("请先测试服务器连接，再切换");
        serverSwitching=true;
        try{
            ServerProfiles.Profile selected=nativeServers.select(id);
            nativeAccount.cancelForServerSwitch();localAiEngine.cancel();
            runOnUiThread(()->{security.dismissConnection();if(nativeGlass!=null)nativeGlass.dismiss(true);});
            attachmentSpace=null;attachmentNote=null;aiPickerOpen=false;aiSpeechOpen=false;
            runOnUiThread(()->{if(!destroyed&&generation==documentGeneration&&web!=null)web.postDelayed(()->{if(!destroyed&&generation==documentGeneration)recreate();},180);});
            return new JSONObject().put("selected",true).put("serverChanged",true).put("server",selected.toJSON());
        }catch(Exception e){serverSwitching=false;throw e;}
    }
    private JSONObject dispatch(String method,JSONObject args,long generation)throws Exception {
        if(method.startsWith("server."))return method.equals("server.select")?selectServer(args.getString("id"),generation):nativeServers.perform(method,args);
        String active=(method.equals("commit")||method.equals("search")||method.equals("snapshot")||method.equals("sync.activity")||method.equals("sync")||method.equals("device.exportNotes"))?repository.activeSpace():"";
        if(method.startsWith("ui.glass.")&&getPreferences(MODE_PRIVATE).getBoolean("fastMode",false))return new JSONObject().put("accepted",false);
        switch(method){
            case "bootstrap":{
                repository.secureCredentials();JSONObject report=new JSONObject().put("state","not-needed");repository.secureCredentials();repository.ensureLocalWorkspace();security.initialized(generation);new SyncJournal(repository,repository.activeSpace()).recover();SyncPolicy.scheduleSafely(SyncPolicy.read(repository,repository.activeSpace()));return serverSnapshot(repository.snapshot(repository.activeSpace())).put("syncPolicy",SyncPolicy.read(repository,repository.activeSpace())).put("migration",report).put("security",repository.securityStatus());
            }
            case "commit":{String k=args.getString("key");if(!k.equals(active))throw new IllegalStateException("Workspace changed");return repository.commit(k,args.getJSONObject("changes"));}
            case "search":{if(!args.getString("key").equals(active))throw new IllegalStateException("Workspace changed");return new JSONObject().put("notes",repository.search(active,bounded(args,"query",2000),bounded(args,"category",80),args.optBoolean("everywhere")));}
            case "snapshot":return serverSnapshot(repository.snapshot(active));
            case "sync.activity":{
                if(!args.getString("key").equals(active))throw new SecurityException();SyncJournal journal=new SyncJournal(repository,active);String action=args.optString("action", "read");
                if(action.equals("configure")){
                    try{
                        JSONObject policy=NativeSync.configure(repository,active,args.getJSONObject("policy"));
                        return new JSONObject().put("policy",policy).put("saved",true).put("scheduleWarning",SyncPolicy.scheduleSafely(policy));
                    }catch(Exception e){
                        android.util.Log.w("EasybookSyncPolicy","configure_failed:"+operationErrorCode(e)+":"+e.getClass().getSimpleName());
                        throw e;
                    }
                }
                else if(action.equals("delete")||action.equals("clear")){JSONArray ids=args.optJSONArray("ids");if(ids!=null){if(ids.length()>500)throw new IllegalArgumentException();for(int i=0;i<ids.length();i++)if(ids.getString(i).length()>512)throw new IllegalArgumentException();}journal.delete(ids,action.equals("clear"));}
                else if(!action.equals("read"))throw new IllegalArgumentException();
                return new JSONObject().put("tasks",journal.tasks()).put("policy",SyncPolicy.read(repository,active)).put("running",NativeSync.isRunning(repository,active)).put("runtime",new JSONObject(repository.setting("sync-runtime:"+NoteRepository.spaceId(active),"{}")));
            }
            case "sync":{if(!repository.securityStatus().getBoolean("paired"))throw new CredentialVault.KeyUnavailable();String k=args.getString("key");if(!k.equals(active))throw new IllegalStateException("Workspace changed");return new NativeSync(repository,new NativeSync.HttpsTransport(repository,new DataProtection.Plaintext())).run(k,args.optBoolean("manual"));}
            case "attachment.pick":{String space=repository.activeSpace(),noteId=bounded(args,"noteId",36),kind=bounded(args,"kind",10);if(!kind.matches("media|files"))throw new IllegalArgumentException();if(repository.row(space,"note",noteId)==null)throw new SecurityException();runOnUiThread(()->{if(destroyed||generation!=documentGeneration)return;if(attachmentSpace!=null){notifyJs("请先完成当前选择");return;}attachmentSpace=space;attachmentNote=noteId;attachmentGeneration=generation;try{Intent picker;if(kind.equals("media")&&android.os.Build.VERSION.SDK_INT>=33){picker=new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES);picker.putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX,android.provider.MediaStore.getPickImagesMaxLimit());}else picker=documentPicker(kind);try{startActivityForResult(picker,83);}catch(ActivityNotFoundException e){startActivityForResult(documentPicker(kind),83);}}catch(Exception e){attachmentSpace=null;attachmentNote=null;notifyJs("无法打开系统选择器，请稍后重试");pickerFinished(generation);}});return new JSONObject().put("picker",true);}
            case "ui.performance":{if(!(args.get("enabled") instanceof Boolean))throw new IllegalArgumentException();boolean enabled=args.getBoolean("enabled");if(!getPreferences(MODE_PRIVATE).edit().putBoolean("fastMode",enabled).commit())throw new IOException("Preference not saved");runOnUiThread(()->{if(nativeGlass!=null){nativeGlass.dismiss(true);nativeGlass.clearFormatFrame();}});return new JSONObject().put("enabled",enabled);}
            case "device.update":{String action=bounded(args,"action",8);
                if(action.equals("policy"))return appUpdater.checkVersionPolicy();
                if(action.equals("check"))return appUpdater.check();
                if(action.equals("state"))return appUpdater.state();
                if(action.equals("download"))return appUpdater.download();
                if(action.equals("cancel"))return appUpdater.cancel();
                if(action.equals("install"))return appUpdater.install();
                if(action.equals("open")){openAppRelease();return new JSONObject().put("opened",true);}
                throw new IllegalArgumentException();}
            case "device.webOta":{String action=bounded(args,"action",8);
                if(action.equals("uiReady")){runOnUiThread(()->{if(!destroyed&&generation==documentGeneration){updateUiReady=true;if(ready)webOta.ready();}});return new JSONObject().put("ok",true);}
                if(action.equals("check"))return webOta.status();
                if(action.equals("install"))return webOta.install();
                if(action.equals("restart")){
                    if(!webOta.needsRestart())return new JSONObject().put("restarting",false);
                    // Reply to the current bridge request before recreating the WebView.
                    runOnUiThread(()->{if(!destroyed&&ready&&generation==documentGeneration&&web!=null)
                        web.postDelayed(()->{if(!destroyed&&generation==documentGeneration)recreate();},180);
                    });
                    return new JSONObject().put("restarting",true);
                }
                throw new IllegalArgumentException();}
            case "attachment.get":{String space=repository.activeSpace(),id=bounded(args,"id",64);requireAttachmentReference(space,id);return repository.attachments.get(space,id);}
            case "attachment.restore":{String space=repository.activeSpace();JSONArray files=args.getJSONArray("files");if(files.length()>100)throw new IllegalArgumentException();for(int i=0;i<files.length();i++){JSONObject f=files.getJSONObject(i);repository.attachments.accept(space,f.getString("id"),f);repository.saveAttachment(space,new JSONObject(f.toString()).put("data",JSONObject.NULL).put("dirty",true));}return new JSONObject().put("restored",files.length());}
            case "attachment.open":case "attachment.share":{String space=repository.activeSpace(),id=bounded(args,"id",64);requireAttachmentReference(space,id);JSONObject f=repository.attachments.get(space,id);if(!f.optBoolean("available"))throw new IOException("Attachment only on original device");openNativeFile(f,method.equals("attachment.share"),generation);return new JSONObject().put("opened",true);}
            case "attachment.export":{String space=repository.activeSpace(),id=bounded(args,"id",64);requireAttachmentReference(space,id);JSONObject f=repository.attachments.get(space,id);if(!f.optBoolean("available"))throw new IOException("Attachment only on original device");File bytes=repository.attachments.file(space,id);runOnUiThread(()->{if(destroyed||generation!=documentGeneration)return;attachmentExport=bytes;attachmentExportName=AttachmentStore.cleanName(f.optString("name","附件"));Intent i=new Intent(Intent.ACTION_CREATE_DOCUMENT);i.addCategory(Intent.CATEGORY_OPENABLE);i.setType("application/octet-stream");i.putExtra(Intent.EXTRA_TITLE,attachmentExportName);startActivityForResult(i,84);});return new JSONObject().put("picker",true);}
            case "security.account":nativeAccount.open();return new JSONObject().put("externalBrowser",true);
            case "account.passkey":if(!(args.get("register") instanceof Boolean)||args.has("name")&&!(args.get("name") instanceof String)||args.optString("name").length()>100)throw new SecurityException("Invalid account request");nativeAccount.passkey(args.getBoolean("register"),args.optString("name",""));return new JSONObject().put("pending",true);
            case "account.qr.show":nativeAccount.beginQr();return new JSONObject().put("pending",true);
            case "account.qr.scan":nativeAccount.scanQr();return new JSONObject().put("pending",true);
            case "account.browser":nativeAccount.beginBrowser();return new JSONObject().put("externalBrowser",true);
            case "account.resume":nativeAccount.resume();return new JSONObject().put("pending",true);
            case "account.login":nativeAccount.begin();return new JSONObject().put("externalBrowser",true);
            case "membership.status":return nativeAccount.membershipStatus();
            case "membership.open":{NativeAccount.token(repository);runOnUiThread(()->startActivity(new android.content.Intent(this,MembershipActivity.class)));return new JSONObject().put("opened",true);}
            case "account.status":return nativeAccount.publicStatus();
            case "workspace.action":{
                String action=bounded(args,"action",16);
                if(NativeSync.isRunning(repository,repository.activeSpace())&&!action.equals("list")&&!action.equals("listCached"))throw new IllegalStateException("Sync running");
                JSONObject result=WorkspaceClient.perform(repository,action,args);
                if(action.equals("select")||action.equals("create")||action.equals("rotate")||action.equals("mode"))runOnUiThread(()->{if(!destroyed&&generation==documentGeneration)web.reload();});
                return result;
            }
            case "conflict.resolve":repository.resolveConflict(repository.activeSpace(),bounded(args,"id",36),bounded(args,"choice",16));return serverSnapshot(repository.snapshot(repository.activeSpace()));
            case "account.manage":return nativeAccount.manage(args);
            case "sandbox.status":return AgentSandboxNetwork.status(this);
            case "sandbox.configure":return AgentSandboxNetwork.configure(this,args);
            case "sandbox.fetch":return AgentSandboxNetwork.fetch(this,bounded(args,"url",2048));
            case "sandbox.vm.status":return AgentVmBridge.status(this);
            case "sandbox.vm.permission.request":return AgentVmBridge.requestPermission(this);
            case "sandbox.vm.configure":return AgentVmBridge.configure(this,args);
            case "sandbox.vm.execute":return AgentVmBridge.run(this,args,repository.activeSpace());
            case "sandbox.vm.manage":return AgentVmBridge.manage(this,bounded(args,"action",20));
            case "sandbox.export":{
                String name=AttachmentStore.cleanName(bounded(args,"name",100));
                String content=bounded(args,"content",131072);
                if(content.getBytes(StandardCharsets.UTF_8).length>131072)throw new SecurityException("文件过大");
                File dir=new File(getCacheDir(),"shared/sandbox");if(!dir.exists()&&!dir.mkdirs())throw new IOException("无法准备导出目录");
                File output=new File(dir,name);
                try(FileOutputStream out=new FileOutputStream(output)){out.write(content.getBytes(StandardCharsets.UTF_8));}
                long exportGeneration=documentGeneration;
                runOnUiThread(()->{
                    if(destroyed||exportGeneration!=documentGeneration)return;
                    attachmentExport=output;attachmentExportName=name;
                    Intent intent=new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("text/plain");intent.putExtra(Intent.EXTRA_TITLE,name);
                    startActivityForResult(intent,84);
                });
                return new JSONObject().put("picker",true);
            }
            case "ai.local.status":return localAiModels.status().put("errors",localAiModels.errors()).put("runtime",localAiRuntime.status());
            case "ai.local.runtime.install":return localAiRuntime.install();
            case "ai.local.runtime.cancel":localAiRuntime.cancel();return localAiRuntime.status();
            case "ai.local.runtime.delete":{
                if(localAiEngine.busy())throw new IllegalStateException("请等待本地 AI 生成结束");
                localAiEngine.unload();localAiRuntime.delete();return localAiRuntime.status();
            }
            case "ai.local.install":return localAiModels.install(bounded(args,"model",40));
            case "ai.local.download.cancel":localAiModels.cancel(bounded(args,"model",40));return localAiModels.status();
            case "ai.local.delete":{
                if(localAiEngine.busy())throw new IllegalStateException("请等待本地 AI 生成结束");
                localAiEngine.unload();localAiModels.delete(bounded(args,"model",40));return localAiModels.status();
            }
            case "ai.local.generate":{
                String requestId=bounded(args,"id",70),model=bounded(args,"model",40),prompt=bounded(args,"prompt",16000);
                if(!requestId.matches("[a-f0-9-]{20,70}")||prompt.trim().isEmpty())throw new IllegalArgumentException("Invalid local AI request");
                File verified=localAiModels.installedPath(model);
                if(!localAiRuntime.installed())throw new IllegalStateException("请先在 AI 设置中安装本地推理运行组件");
                localAiEngine.generate(requestId,model,verified,prompt,event->runOnUiThread(()->{
                    if(!destroyed&&!serverSwitching&&repository.isActiveProfile()&&ready&&generation==documentGeneration&&LOCAL.equals(web.getUrl()))
                        web.evaluateJavascript("window.easybookLocalAiEvent&&window.easybookLocalAiEvent("+event.toString()+")",null);
                }));
                return new JSONObject().put("accepted",true);
            }
            case "ai.local.cancel":localAiEngine.cancel();return new JSONObject().put("accepted",true);
            case "ai.mcp.open":nativeAccount.openMcpOAuth(bounded(args,"url",2048));return new JSONObject().put("externalBrowser",true);
            case "ai.web.search.assist":{
                String query=bounded(args,"query",400).trim(),token=bounded(args,"token",70);
                if(query.isEmpty()||!token.matches("[a-f0-9-]{20,70}"))throw new IllegalArgumentException("Invalid search request");
                runOnUiThread(()->{
                    if(destroyed||generation!=documentGeneration||serverSwitching||!repository.isActiveProfile())return;
                    if(aiSearchToken!=null){deliverAiSearch(token,null);return;}
                    aiSearchToken=token;aiSearchGeneration=generation;
                    startActivityForResult(new Intent(this,WebSearchActivity.class)
                        .putExtra(WebSearchActivity.QUERY,query).putExtra(WebSearchActivity.TOKEN,token),WebSearchActivity.REQUEST);
                });
                return new JSONObject().put("accepted",true);
            }
            case "ai.web.search.open":{
                String query=bounded(args,"query",400).trim();
                if(query.isEmpty())throw new IllegalArgumentException("Search query required");
                Uri url=Uri.parse("https://duckduckgo.com/").buildUpon().appendQueryParameter("q",query).build();
                runOnUiThread(()->{if(!destroyed&&generation==documentGeneration)try{startActivity(new Intent(Intent.ACTION_VIEW,url));}catch(ActivityNotFoundException error){new DeviceActions().copy(url.toString());}});
                return new JSONObject().put("externalBrowser",true);
            }
            case "ai.mcp":return nativeAccount.ai(new JSONObject(args.toString()).put("action","mcp"));
            case "ai.preferences":return nativeAccount.ai(new JSONObject(args.toString()).put("action","preferences"));
            case "ai.config":return nativeAccount.ai(new JSONObject().put("action","config"));
            case "ai.credential":return nativeAccount.ai(new JSONObject(args.toString()).put("action","credential"));
            case "ai.models":return nativeAccount.ai(new JSONObject(args.toString()).put("action","models"));
            case "ai.select":return nativeAccount.ai(new JSONObject(args.toString()).put("action","select"));
            case "ai.chat":return nativeAccount.ai(new JSONObject(args.toString()).put("action","chat"));
            case "ai.stream.start":{
                String id=bounded(args,"id",70);
                if(!id.matches("[a-f0-9-]{20,70}"))throw new IllegalArgumentException("Invalid AI stream ID");
                String action="web_search".equals(args.optString("purpose"))?"search":"chat";
                nativeAccount.startAiStream(new JSONObject(args.toString()).put("action",action).put("stream",true),event->runOnUiThread(()->{
                    if(!destroyed&&!serverSwitching&&repository.isActiveProfile()&&ready&&generation==documentGeneration&&LOCAL.equals(web.getUrl())){
                        String callback="reasoning".equals(event.optString("type"))?"window.easybookByokReasoning":"window.easybookByokEvent";
                        web.evaluateJavascript(callback+"&&"+callback+"("+event.toString()+")",null);
                    }
                }));
                return new JSONObject().put("accepted",true);
            }
            case "ai.stream.cancel":nativeAccount.cancelAiStream(bounded(args,"id",70));return new JSONObject().put("accepted",true);
            case "ai.execute":return nativeAccount.ai(new JSONObject(args.toString()).put("action","execute"));
            case "ai.attachment.pick":{
                runOnUiThread(()->{if(destroyed||generation!=documentGeneration||aiPickerOpen)return;aiPickerOpen=true;
                    Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("*/*");
                    picker.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","application/pdf","text/plain","text/*","application/json"});
                    picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    try{startActivityForResult(picker,86);}catch(ActivityNotFoundException e){aiPickerOpen=false;notifyJs("设备未提供文件选择器");}
                });return new JSONObject().put("picker",true);
            }
            case "ai.speech":{
                runOnUiThread(()->{if(destroyed||generation!=documentGeneration)return;
                    Intent intent=new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
                    intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL,android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
                    intent.putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT,"向 Easybook AI 语音输入");
                    intent.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE,java.util.Locale.getDefault().toLanguageTag());
                    try{aiSpeechOpen=true;startActivityForResult(intent,87);}catch(ActivityNotFoundException e){aiSpeechOpen=false;notifyJs("没有可用的系统语音识别服务");}
                });return new JSONObject().put("started",true);
            }
            case "account.devices":return nativeAccount.devices();
            case "account.device.revoke":return nativeAccount.revokeDevice(bounded(args,"id",36));
            case "account.logout":nativeAccount.signOut();return new JSONObject().put("pending",true);
            case "security.mcp":security.mcpPairing();return new JSONObject().put("nativeDialog",true);
            case "security.pair":security.pairing(()->{if(!destroyed&&generation==documentGeneration)web.reload();});return new JSONObject().put("nativeDialog",true);
            case "security.status":return repository.securityStatus();
            case "migration.cleaned":if(!repository.setting("rendererCredentials","").equals("cleared")){repository.scrubDeletedPages();repository.setSetting("rendererCredentials","cleared");}return new JSONObject().put("verified",true);
            case "migration.retry":return repository.secureCredentials();
            case "migration.status":return new JSONObject().put("reports",repository.migrationReports()).put("security",repository.securityStatus()).put("rendererCredentials",repository.setting("rendererCredentials","pending"));
            case "migration.rollback":repository.rollbackSecurity();return new JSONObject().put("verified",true).put("mode","native-encrypted");
            case "ui.glass.dismiss":{
                if(nativeGlass!=null)runOnUiThread(()->{if(!destroyed && ready && generation==documentGeneration)nativeGlass.dismiss(true);});
                return new JSONObject();
            }
            case "ui.glass.invalidate":{
                if(nativeGlass!=null)runOnUiThread(()->{if(!destroyed && ready && generation==documentGeneration)nativeGlass.refreshBackdrop();});
                return new JSONObject();
            }
            case "ui.glass.chrome":case "ui.glass.pdf":case "ui.glass.sync":case "ui.glass.dock":case "ui.glass.move":case "ui.glass.toolbar":case "ui.glass.format":{
                boolean available=BuildConfig.NATIVE_GLASS_PROTOTYPE && android.os.Build.VERSION.SDK_INT>=33 && nativeGlass!=null;
                if(!available)return new JSONObject().put("accepted",false);
                if(method.equals("ui.glass.pdf")&&(args.getInt("slot")<0||args.getInt("slot")>7))throw new IllegalArgumentException();
                if(method.equals("ui.glass.dock")&&(args.getInt("slot")<0||args.getInt("slot")>2))throw new IllegalArgumentException();
                if(method.equals("ui.glass.chrome")&&(args.getInt("slot")<0||args.getInt("slot")>2))throw new IllegalArgumentException();
                if(!(args.get("visible") instanceof Boolean))throw new IllegalArgumentException();
                if(method.equals("ui.glass.dock")&&args.has("focused")&&!(args.get("focused") instanceof Boolean))throw new IllegalArgumentException();
                if(args.getBoolean("visible")){
                    if(method.equals("ui.glass.move")||method.equals("ui.glass.sync")){double scroll=args.getDouble("scrollTop"),bottom=args.getDouble("bottomCorner");if(!Double.isFinite(scroll)||scroll<0||scroll>100000||!Double.isFinite(bottom)||bottom<0||bottom>10000)throw new IllegalArgumentException();}
                    if(method.equals("ui.glass.toolbar")){double scroll=args.getDouble("scrollLeft");if(!Double.isFinite(scroll)||scroll<0||scroll>100000)throw new IllegalArgumentException();}
                    if(method.equals("ui.glass.chrome")){double scroll=args.getDouble("scrollTop");if(!Double.isFinite(scroll)||scroll<0||scroll>100000)throw new IllegalArgumentException();}
                    for(String field:new String[]{"left","top","width","height","viewportWidth","opacity","corner"}){
                        double value=args.getDouble(field);if(!Double.isFinite(value)||Math.abs(value)>10000)throw new IllegalArgumentException();
                    }
                    if(args.getDouble("width")<1||args.getDouble("height")<1||args.getDouble("viewportWidth")<1||!(args.get("dark") instanceof Boolean))throw new IllegalArgumentException();
                    if(args.getDouble("opacity")<0||args.getDouble("opacity")>1||args.getDouble("corner")<0)throw new IllegalArgumentException();
                    if(!(args.get("mounted") instanceof Boolean)||args.optInt("revision",-1)<0)throw new IllegalArgumentException();
                    if(args.has("content")){
                        JSONObject content=args.getJSONObject("content");
                        for(String field:new String[]{"html","css","symbols","rootStyle","bodyClass","panel","theme"}){
                            if(!(content.get(field) instanceof String)||content.getString(field).length()>180000)throw new IllegalArgumentException();
                        }
                        if(content.toString().length()>260000)throw new IllegalArgumentException();
                    }
                }
                runOnUiThread(()->{if(!destroyed && ready && generation==documentGeneration){glassGeneration=generation;if(method.equals("ui.glass.chrome"))nativeGlass.updateChromeFrame(args);else if(method.equals("ui.glass.pdf"))nativeGlass.updatePdfFrame(args);else if(method.equals("ui.glass.sync"))nativeGlass.updateSyncFrame(args);else if(method.equals("ui.glass.dock"))nativeGlass.updateDockFrame(args);else if(method.equals("ui.glass.move"))nativeGlass.updateMoveFrame(args);else if(method.equals("ui.glass.toolbar"))nativeGlass.updateToolbarFrame(args);else nativeGlass.updateFormatFrame(args);}});
                return new JSONObject().put("accepted",true);
            }
            case "ui.glass.palette":{
                String color=bounded(args,"color",7);if(!color.matches("(?:#[0-9a-fA-F]{6})?"))throw new IllegalArgumentException();
                if(nativeGlass!=null)runOnUiThread(()->{if(!destroyed&&ready&&generation==documentGeneration)nativeGlass.updatePaletteSelection(color);});return new JSONObject();
            }
            case "ui.glass.anchor":{
                for(String field:new String[]{"anchorLeft","anchorTop","anchorRight","anchorBottom","viewportWidth","viewportHeight"}){
                    double value=args.getDouble(field);if(!Double.isFinite(value)||value<0||value>10000)throw new IllegalArgumentException();
                }
                if(args.getDouble("viewportWidth")<1||args.getDouble("viewportHeight")<1)throw new IllegalArgumentException();
                if(nativeGlass!=null)runOnUiThread(()->{if(!destroyed&&ready&&generation==documentGeneration)nativeGlass.updateMenuAnchor(args);});return new JSONObject();
            }
            case "ui.glass.menu":{
                boolean available=BuildConfig.NATIVE_GLASS_PROTOTYPE && android.os.Build.VERSION.SDK_INT>=33 && nativeGlass!=null;
                if(!available)return new JSONObject().put("accepted",false);
                double right=args.getDouble("right"),bottom=args.getDouble("bottom"),width=args.getDouble("viewportWidth");
                if(!Double.isFinite(right)||!Double.isFinite(bottom)||!Double.isFinite(width)||right<0||bottom<0||width<1||width>10000||right>width+1||bottom>10000)throw new IllegalArgumentException();
                if(!args.getString("layout").matches("list|grid")||!args.getString("sort").matches("title|updated")||!(args.get("dark") instanceof Boolean))throw new IllegalArgumentException();
                if(args.has("placement")){
                    if(!args.getString("placement").matches("above|below"))throw new IllegalArgumentException();
                    for(String field:new String[]{"anchorLeft","anchorTop","anchorRight","anchorBottom","viewportHeight"}){
                        double value=args.getDouble(field);if(!Double.isFinite(value)||value<0||value>10000)throw new IllegalArgumentException();
                    }
                    if(args.getDouble("viewportHeight")<1)throw new IllegalArgumentException();
                }
                String kind=args.optString("kind","list");
                if(!kind.matches("list|link|actions|move|attachment|palette|context"))throw new IllegalArgumentException();
                if(args.optString("title").length()>120||args.optString("value").length()>2048)throw new IllegalArgumentException();
                if(!kind.equals("list")){
                    org.json.JSONArray items=args.getJSONArray("items");if(items.length()>96)throw new IllegalArgumentException();
                    if(kind.equals("palette")){
                        if(items.length()>16)throw new IllegalArgumentException();
                        for(int i=0;i<items.length();i++)if(!items.getJSONObject(i).optString("color").matches("(?:#[0-9a-fA-F]{6})?"))throw new IllegalArgumentException();
                    }
                    for(int i=0;i<items.length();i++){JSONObject item=items.getJSONObject(i);
                        if(!item.getString("id").matches("panel-[0-9]{1,4}-[0-9]{1,3}")||item.getString("label").length()>120||item.optString("subtitle").length()>160)throw new IllegalArgumentException();
                        if(kind.equals("attachment")&&item.has("icon")&&!item.getString("icon").matches("media|files|table|link|task"))throw new IllegalArgumentException();}
                }
                runOnUiThread(()->{if(!destroyed && ready && generation==documentGeneration){glassGeneration=generation;if(!nativeGlass.show(args))web.evaluateJavascript("window.easybookNativeGlassFallback && window.easybookNativeGlassFallback()",null);}});
                return new JSONObject().put("accepted",true);
            }
            case "ui.ready":runOnUiThread(()->{
                if(destroyed||generation!=documentGeneration)return;
                ready=true;
                if(nativeGlass!=null){
                    updateDockPowerMode();
                    web.evaluateJavascript("window.EasybookNativeUiReady=true;window.easybookSyncDockSearchSurface?.()",null);
                }
                refreshAppearance(systemDark());
                if(launchAnimation!=null)launchAnimation.revealWhenDrawn(web);
                if(updateUiReady)webOta.ready();
                webOta.checkAsync();
                receiveShare(getIntent());
            });return new JSONObject();
            case "device.theme":{String mode=bounded(args,"value",10);if(!mode.matches("auto|light|dark"))throw new IllegalArgumentException();new DeviceActions().theme(mode);break;}
            case "device.haptic":runOnUiThread(()->web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP));break;
            case "device.copy":new DeviceActions().copy(bounded(args,"value",100000));break;
            case "device.share":new DeviceActions().share(bounded(args,"title",200),bounded(args,"text",60500));break;
            case "device.exportNotes":{JSONObject snapshot=repository.snapshot(active);JSONArray files=new JSONArray(),metas=repository.rows(active,"attachment");long backupSize=0;for(int i=0;i<metas.length();i++){JSONObject meta=metas.getJSONObject(i);backupSize+=meta.optLong("size");if(meta.optLong("size")>5*1024*1024||backupSize>20*1024*1024||!repository.attachments.file(active,meta.getString("id")).isFile()){runOnUiThread(()->notifyJs("JSON备份未导出：大附件请先逐个保存到设备；仅原设备附件请在原设备导出"));return new JSONObject().put("exported",false);}files.put(repository.attachments.payload(active,meta.getString("id")));}new DeviceActions().exportNotes(new JSONObject().put("format","easybook-json-v1").put("notes",snapshot.getJSONArray("notes")).put("folders",snapshot.getJSONArray("folders")).put("attachments",files).toString());break;}
            case "device.importNotes":new DeviceActions().importNotes();break;
            default:throw new IllegalArgumentException("Unknown method");
        }
        return new JSONObject();
    }
    private void openNativeFile(JSONObject f,boolean share,long generation)throws Exception{
        File dir=new File(getCacheDir(),"shared");dir.mkdirs();long cutoff=System.currentTimeMillis()-24L*60*60*1000;File[] stale=dir.listFiles();if(stale!=null)for(File file:stale)if(file.lastModified()<cutoff)file.delete();
        File group=new File(dir,f.getString("id"));group.mkdirs();File target=new File(group,AttachmentStore.cleanName(f.getString("name")));try(InputStream in=new FileInputStream(repository.attachments.file(repository.activeSpace(),f.getString("id")));FileOutputStream out=new FileOutputStream(target)){AttachmentStore.copy(in,out,AttachmentStore.MAX);}
        Uri uri=androidx.core.content.FileProvider.getUriForFile(this,getPackageName()+".files",target);String mime=f.optString("mime","application/octet-stream");
        runOnUiThread(()->{if(destroyed||generation!=documentGeneration)return;try{Intent intent;if(share){intent=new Intent(Intent.ACTION_SEND);intent.setType(mime);intent.putExtra(Intent.EXTRA_STREAM,uri);intent.setClipData(ClipData.newRawUri("附件",uri));}else{intent=new Intent(Intent.ACTION_VIEW);intent.setDataAndType(uri,mime);}intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);startActivity(share?Intent.createChooser(intent,"分享附件"):intent);}catch(ActivityNotFoundException e){notifyJs("没有可用的查看应用，请保存后打开");}});
    }
    private void requireAttachmentReference(String space,String id)throws Exception{AttachmentStore.validId(id);JSONArray notes=repository.rows(space,"note");for(int i=0;i<notes.length();i++)if(DocumentModel.assets(notes.getJSONObject(i).getJSONObject("document")).contains(id))return;throw new SecurityException("Unreferenced attachment");}
    public class DeviceActions {
        public void theme(String value) { runOnUiThread(() -> {
            getPreferences(MODE_PRIVATE).edit().putString("themeMode",value).apply();
            refreshAppearance(systemDark());
        }); }
        public void copy(String value) { runOnUiThread(() -> {
            ((ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Easybook", value));
        }); }
        public void haptic() { runOnUiThread(() -> web.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)); }
        public void share(String title, String text) { runOnUiThread(() -> {
            Intent i = new Intent(Intent.ACTION_SEND); i.setType("text/plain");
            i.putExtra(Intent.EXTRA_SUBJECT,title); i.putExtra(Intent.EXTRA_TEXT,text);
            startActivity(Intent.createChooser(i,"分享笔记"));
        }); }
        public void exportNotes(String value) { runOnUiThread(() -> {
            if (value.length() > 50000000) { notifyJs("备份过大，请分批整理"); return; }
            pendingExport = value;
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/json"); i.putExtra(Intent.EXTRA_TITLE,"Easybook-backup.json");
            startActivityForResult(i, 81);
        }); }
        public void importNotes() { runOnUiThread(() -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT); i.addCategory(Intent.CATEGORY_OPENABLE); i.setType("*/*");
            startActivityForResult(i, 82);
        }); }
    }
    private void notifyJs(String text) { web.evaluateJavascript("window.showNativeMessage && window.showNativeMessage("+JSONObject.quote(text)+")",null); }
    private void deliverAiSearch(String token,String results){
        if(destroyed||serverSwitching||!ready||!repository.isActiveProfile()||!LOCAL.equals(web.getUrl()))return;
        web.evaluateJavascript("window.easybookWebSearchResult&&window.easybookWebSearchResult("
            +JSONObject.quote(token)+","+(results==null?"null":JSONObject.quote(results))+")",null);
    }
    @Override public void onRequestPermissionsResult(int requestCode,String[] permissions,int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==AgentVmBridge.REQUEST_PERMISSION_CODE&&!destroyed&&web!=null){
            // A user-tapped prompt; reflect the grant/denial without retrying automatically.
            web.evaluateJavascript("if(typeof refreshAiVmStatus==='function')refreshAiVmStatus()",null);
        }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if(request==AgentBrowserClient.REQUEST){if(agentBrowser!=null)agentBrowser.activityReturned(result);return;}
        if(request==WebSearchActivity.REQUEST){
            String token=aiSearchToken;aiSearchToken=null;
            if(token!=null&&aiSearchGeneration==documentGeneration){
                boolean matched=result==RESULT_OK&&data!=null&&token.equals(data.getStringExtra(WebSearchActivity.TOKEN));
                String results=matched?data.getStringExtra(WebSearchActivity.RESULTS):null;
                deliverAiSearch(token,results!=null&&results.length()<=WebSearchActivity.MAX_RESULT_JSON_CHARS?results:null);
            }
            return;
        }
        if(request==85){if(result==RESULT_OK&&data!=null&&nativeAccount!=null&&repository.profile().origin.equals(data.getStringExtra(QrScanActivity.EXTRA_SERVER_ORIGIN)))nativeAccount.approveScannedQr(data.getStringExtra(QrScanActivity.EXTRA_CHALLENGE_ID));return;}
        if(request==87){if(!aiSpeechOpen)return;aiSpeechOpen=false;if(result==RESULT_OK&&data!=null){java.util.ArrayList<String> texts=data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);if(texts!=null&&!texts.isEmpty()&&texts.get(0)!=null)web.evaluateJavascript("window.receiveAiTranscript&&window.receiveAiTranscript("+JSONObject.quote(texts.get(0))+")",null);}return;}
        if(request==86){boolean pendingPicker=aiPickerOpen;aiPickerOpen=false;if(!pendingPicker)return;if(result!=RESULT_OK||data==null||data.getData()==null)return;final Uri aiUri=data.getData();final long aiGeneration=documentGeneration;
            io.execute(()->{try{JSONObject file=readAiFile(aiUri);runOnUiThread(()->{if(!destroyed&&aiGeneration==documentGeneration)web.evaluateJavascript("window.receiveAiFile&&window.receiveAiFile("+file.toString()+")",null);});}
                catch(Exception e){runOnUiThread(()->notifyJs("AI 附件无法读取或超过限制；请尝试较小文件"));}});
            return;
        }
        if (request == 81 && (result != RESULT_OK || data == null)) {pendingExport = null; return;}
        if(request==84&&(result!=RESULT_OK||data==null)){attachmentExport=null;return;}
        if(request==83){final String space=attachmentSpace,noteId=attachmentNote;final long generation=attachmentGeneration;attachmentSpace=null;attachmentNote=null;if(space==null)return;java.util.LinkedHashSet<Uri> selected=new java.util.LinkedHashSet<>();if(result==RESULT_OK&&data!=null){if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)selected.add(data.getClipData().getItemAt(i).getUri());if(data.getData()!=null)selected.add(data.getData());}if(selected.isEmpty()){pickerFinished(generation);return;}final int flags=data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION;io.execute(()->{for(Uri uri:selected){if(uri==null||!"content".equals(uri.getScheme()))continue;boolean persisted=false;try{try{getContentResolver().takePersistableUriPermission(uri,flags);persisted=true;}catch(SecurityException ignored){}try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException();String name="附件";try(android.database.Cursor cursor=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){if(cursor!=null&&cursor.moveToFirst())name=cursor.getString(0);}JSONObject meta=repository.attachments.saveStream(space,name,getContentResolver().getType(uri),in,true,null,-1);runOnUiThread(()->{if(!destroyed&&generation==documentGeneration)web.evaluateJavascript("window.receiveAttachment("+JSONObject.quote(space)+","+JSONObject.quote(noteId)+","+meta.toString()+")",null);});}}catch(Exception e){runOnUiThread(()->notifyJs("附件未添加：单文件最多1 GB，请检查读取权限及存储空间后重试"));}finally{if(persisted)try{getContentResolver().releasePersistableUriPermission(uri,flags);}catch(SecurityException ignored){}}}pickerFinished(generation);});return;}
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if(request==84){final File bytes=attachmentExport;attachmentExport=null;if(bytes==null)return;io.execute(()->{try(OutputStream out=getContentResolver().openOutputStream(uri)){if(out==null)throw new IOException();try(InputStream in=new FileInputStream(bytes)){AttachmentStore.copy(in,out,AttachmentStore.MAX);}runOnUiThread(()->notifyJs("附件已保存"));}catch(Exception e){runOnUiThread(()->notifyJs("附件保存失败，可重试"));}});return;}
        if (request == 81 && pendingExport != null) {
            final String value = pendingExport; pendingExport = null;
            io.execute(() -> { try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                if (out == null) throw new IOException(); out.write(value.getBytes(StandardCharsets.UTF_8));
                runOnUiThread(() -> notifyJs("备份已保存"));
            } catch (IOException e) {runOnUiThread(() -> notifyJs("备份保存失败，请重试"));} });
        } else if (request == 82) io.execute(() -> {
            try (InputStream in = getContentResolver().openInputStream(uri); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                if (in == null) throw new IOException(); byte[] buf = new byte[8192]; int n;
                while ((n=in.read(buf))!=-1) { if (out.size()+n>50000000) throw new IOException(); out.write(buf,0,n); }
                String text = out.toString("UTF-8");
                runOnUiThread(() -> web.evaluateJavascript("window.importBackupText("+JSONObject.quote(text)+")",null));
            } catch (IOException e) {runOnUiThread(() -> notifyJs("无法读取文件或备份超过 50 MB"));}
        });
    }
    private JSONObject readAiFile(Uri uri)throws Exception{
        if(!"content".equals(uri.getScheme()))throw new SecurityException("Invalid file URI");
        String name="附件",mime=getContentResolver().getType(uri);
        try(android.database.Cursor c=getContentResolver().query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME,android.provider.OpenableColumns.SIZE},null,null,null)){
            if(c!=null&&c.moveToFirst()){String found=c.getString(0);if(found!=null&&!found.isEmpty())name=AttachmentStore.cleanName(found);long bytes=c.isNull(1)?-1:c.getLong(1);if(bytes>20L*1024*1024)throw new IOException("AI file too large");}
        }
        if(mime==null)mime="application/octet-stream";
        byte[] bytes;
        if(mime.startsWith("image/")){
            android.graphics.BitmapFactory.Options bounds=new android.graphics.BitmapFactory.Options();bounds.inJustDecodeBounds=true;
            try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException();android.graphics.BitmapFactory.decodeStream(in,null,bounds);}
            if(bounds.outWidth<1||bounds.outHeight<1||bounds.outWidth>20000||bounds.outHeight>20000)throw new IOException("Invalid image");
            android.graphics.BitmapFactory.Options opts=new android.graphics.BitmapFactory.Options();opts.inSampleSize=1;
            while(Math.max(bounds.outWidth/opts.inSampleSize,bounds.outHeight/opts.inSampleSize)>1280)opts.inSampleSize*=2;
            android.graphics.Bitmap bitmap;try(InputStream in=getContentResolver().openInputStream(uri)){if(in==null)throw new IOException();bitmap=android.graphics.BitmapFactory.decodeStream(in,null,opts);}
            if(bitmap==null)throw new IOException("Image decode failed");
            ByteArrayOutputStream out=new ByteArrayOutputStream();int quality=78;
            do{out.reset();bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG,quality,out);quality-=10;}while(out.size()>220000&&quality>=38);
            bitmap.recycle();if(out.size()>300000)throw new IOException("Image still too large");
            bytes=out.toByteArray();mime="image/jpeg";name=name.replaceAll("(?i)\\.[a-z0-9]{1,7}$","")+".jpg";
        }else{
            String lower=name.toLowerCase(java.util.Locale.ROOT);
            if(!mime.equals("application/pdf")&&!mime.startsWith("text/")&&!mime.equals("application/json")&&!lower.matches(".*\\.(pdf|txt|md|markdown|csv|json|log)$"))throw new IOException("Unsupported AI attachment");
            try(InputStream in=getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
                if(in==null)throw new IOException();byte[] buffer=new byte[8192];int n;
                while((n=in.read(buffer))!=-1){if(out.size()+n>3*1024*1024)throw new IOException("AI file too large");out.write(buffer,0,n);}
                bytes=out.toByteArray();
            }
        }
        return new JSONObject().put("name",name).put("mime",mime).put("data",android.util.Base64.encodeToString(bytes,android.util.Base64.NO_WRAP));
    }
    private Intent documentPicker(String kind){Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT);picker.addCategory(Intent.CATEGORY_OPENABLE);picker.setType("*/*");picker.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);picker.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);if(kind.equals("media"))picker.putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/*","video/*"});return picker;}
    private void pickerFinished(long generation){runOnUiThread(()->{if(!destroyed&&generation==documentGeneration)web.evaluateJavascript("window.attachmentPickerFinished&&window.attachmentPickerFinished()",null);});}
    private void receiveShare(Intent i) {
        if (ready && Intent.ACTION_SEND.equals(i.getAction()) && "text/plain".equals(i.getType())) {
            String text = i.getStringExtra(Intent.EXTRA_TEXT);
            if (text != null) web.evaluateJavascript("window.receiveSharedText(" + JSONObject.quote(text) + ")", null);
            i.setAction(Intent.ACTION_MAIN);
        }
    }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); setIntent(i); if(nativeAccount==null||!nativeAccount.handle(i))receiveShare(i); }
    private View videoFullscreen;private WebChromeClient.CustomViewCallback videoFullscreenCallback;private int videoSystemUi,videoOrientation;
    private void hideVideoFullscreen(){if(videoFullscreen==null)return;View view=videoFullscreen;WebChromeClient.CustomViewCallback callback=videoFullscreenCallback;videoFullscreen=null;videoFullscreenCallback=null;((ViewGroup)view.getParent()).removeView(view);getWindow().getDecorView().setSystemUiVisibility(videoSystemUi);setRequestedOrientation(videoOrientation);callback.onCustomViewHidden();safeArea.requestApplyInsets();}
    @Override public void onBackPressed() {
        if(videoFullscreen!=null){hideVideoFullscreen();return;}
        if(security!=null && security.back())return;
        if(nativeGlass!=null && nativeGlass.back())return;
        if (!ready) {super.onBackPressed(); return;}
        web.evaluateJavascript("window.handleBack()", handled -> {if (!"true".equals(handled)) MainActivity.super.onBackPressed();});
    }
    @Override protected void onResume(){super.onResume();if(ready&&LOCAL.equals(web.getUrl()))web.evaluateJavascript("window.easybookAgentBrowserChanged?.()",null);updateDockPowerMode();refreshAppearance(systemDark());if(nativeAccount!=null){nativeAccount.resume();accountChanged();}}
    @Override protected void onPause() { if(localAiEngine!=null)localAiEngine.cancel();if(security!=null)security.dismissConnection(); if(nativeGlass!=null)nativeGlass.dismiss(true);web.evaluateJavascript("window.EasybookVideo?.pauseAll();window.persistNow && window.persistNow()", null); super.onPause(); }
    @Override protected void onDestroy() { if(glassPowerReceiver!=null)unregisterReceiver(glassPowerReceiver);if(launchAnimation!=null)launchAnimation.remove(); if(agentBrowser!=null)agentBrowser.close(false); hideVideoFullscreen(); if(nativeAccount!=null){nativeAccount.cancel();nativeAccount.shutdownAiStream();} if(localAiEngine!=null)localAiEngine.shutdown();if(localAiModels!=null)localAiModels.shutdown();if(localAiRuntime!=null)localAiRuntime.shutdown(); if(security!=null)security.dismissConnection(); if(connectivity!=null&&networkCallback!=null)connectivity.unregisterNetworkCallback(networkCallback); if(nativeGlass!=null){nativeGlass.clearFormatFrame();nativeGlass.dismiss(true);}ready=false; destroyed=true;if(WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))WebViewCompat.removeWebMessageListener(web,"EasybookNative");web.destroy();if(appUpdater!=null)appUpdater.shutdown();vmIo.shutdownNow();dockIo.shutdown();io.shutdown();super.onDestroy(); }
}










