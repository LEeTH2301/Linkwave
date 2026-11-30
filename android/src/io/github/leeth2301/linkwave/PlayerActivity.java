package io.github.leeth2301.linkwave;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Rational;
import android.view.View;
import android.webkit.*;
import android.widget.FrameLayout;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class PlayerActivity extends Activity {
    private WebView web;
    private FrameLayout layout;
    private View fullscreen;
    private WebChromeClient.CustomViewCallback fullscreenCallback;
    private ValueCallback<Uri[]> chooser;
    private boolean ready;
    private String pendingLink;
    private String base;
    private ChatControls chat;

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        base="https://"+getPackageName()+"/";
        layout=new FrameLayout(this);
        layout.setBackgroundColor(Color.rgb(18,25,22));
        layout.setOnApplyWindowInsetsListener((view,insets)->{
            view.setPadding(insets.getSystemWindowInsetLeft(),insets.getSystemWindowInsetTop(),
                    insets.getSystemWindowInsetRight(),insets.getSystemWindowInsetBottom());
            return insets.consumeSystemWindowInsets();
        });
        web=new WebView(this);
        chat=new ChatControls(this,web);
        layout.addView(web); setContentView(layout);
        WebSettings settings=web.getSettings();
        settings.setJavaScriptEnabled(true); settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false); settings.setAllowContentAccess(false);
        settings.setMediaPlaybackRequiresUserGesture(false);
        web.setWebViewClient(new WebViewClient(){
            @Override public WebResourceResponse shouldInterceptRequest(WebView view,WebResourceRequest req){
                Uri uri=req.getUrl();
                if(!"https".equals(uri.getScheme()) || !getPackageName().equals(uri.getAuthority()))return null;
                String path=uri.getPath();
                try {
                    if("GET".equals(req.getMethod()) && Arrays.asList("/app.js","/core.js","/library.js","/lyrics.js","/style.css").contains(path)){
                        return new WebResourceResponse(path.endsWith(".css")?"text/css":"text/javascript","UTF-8",getAssets().open(path.substring(1)));
                    }
                    if("GET".equals(req.getMethod()) && path.matches("/captions/[A-Za-z0-9_-]{11}\\.srt")){
                        try{return new WebResourceResponse("text/plain","UTF-8",getAssets().open(path.substring(1)));}
                        catch(FileNotFoundException missing){return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",null,new ByteArrayInputStream(new byte[0]));}
                    }
                    if("GET".equals(req.getMethod()) && path.startsWith("/api/")){
                        String json=PublicMusic.request(path,uri);
                        return response("application/json",json);
                    }
                }catch(Exception e){
                    return response("application/json","{\"error\":"+JSONObject.quote(e.getMessage()==null?"요청에 실패했습니다.":e.getMessage())+"}");
                }
                return new WebResourceResponse("text/plain","UTF-8",404,"Not Found",null,new ByteArrayInputStream(new byte[0]));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){
                if(!r.isForMainFrame())return !"https".equals(r.getUrl().getScheme()) && !"about".equals(r.getUrl().getScheme());
                if(r.hasGesture() && ready && base.equals(v.getUrl())){
                    if((base+"chat-account").equals(r.getUrl().toString())){chat.settings();return true;}
                    if((base+"chat-translate").equals(r.getUrl().toString())){chat.translate();return true;}
                }
                if(r.hasGesture() && (base+"pip").equals(r.getUrl().toString())){
                    if(!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
                            || !enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16,9)).build()))
                        web.evaluateJavascript("notify('이 기기에서는 작은 화면 재생을 사용할 수 없습니다.')",null);
                }
                return true;
            }
            @Override public void onPageFinished(WebView v,String url){
                if(base.equals(url)){ready=true;deliverLink();}
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            @Override public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> callback,FileChooserParams params){
                if(chooser!=null)chooser.onReceiveValue(null);
                chooser=callback;
                Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE);
                String[] types=params.getAcceptTypes();
                picker.setType(types.length==1 && types[0].equals("audio/*")?"audio/*":"*/*");
                try{startActivityForResult(picker,7);}catch(android.content.ActivityNotFoundException e){chooser.onReceiveValue(null);chooser=null;}
                return true;
            }
            @Override public void onShowCustomView(View v,CustomViewCallback callback){
                if(fullscreen!=null){callback.onCustomViewHidden();return;}
                fullscreen=v;fullscreenCallback=callback;layout.addView(v);web.setVisibility(View.GONE);
            }
            @Override public void onHideCustomView(){exitFullscreen();}
        });
        pendingLink=saved!=null?saved.getString("pending"):shared(getIntent());
        try(InputStream in=getAssets().open("index.html")){
            web.loadDataWithBaseURL(base,PublicMusic.read(in,128*1024),"text/html","UTF-8",base);
        }catch(IOException e){throw new IllegalStateException(e);}
    }
    private static WebResourceResponse response(String type,String value){
        return new WebResourceResponse(type,"UTF-8",new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)));
    }
    private static String shared(Intent i){
        return i!=null && Intent.ACTION_SEND.equals(i.getAction()) && "text/plain".equals(i.getType())?i.getStringExtra(Intent.EXTRA_TEXT):null;
    }
    private void deliverLink(){
        if(ready && pendingLink!=null){
            web.evaluateJavascript("receiveLink("+JSONObject.quote(pendingLink)+")",null);pendingLink=null;
        }
    }
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);pendingLink=shared(i);deliverLink();}
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);state.putString("pending",pendingLink);}
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==7 && chooser!=null){
            Uri uri=result==RESULT_OK && data!=null?data.getData():null;
            chooser.onReceiveValue(uri!=null && "content".equals(uri.getScheme())?new Uri[]{uri}:null);chooser=null;
        }
    }
    @Override public void onPictureInPictureModeChanged(boolean pip,Configuration config){
        super.onPictureInPictureModeChanged(pip,config);
        web.evaluateJavascript("document.body.classList.toggle('pip',"+pip+")",null);
    }
    private void exitFullscreen(){
        if(fullscreen!=null){layout.removeView(fullscreen);fullscreen=null;web.setVisibility(View.VISIBLE);fullscreenCallback.onCustomViewHidden();fullscreenCallback=null;}
    }
    @Override public void onBackPressed(){if(fullscreen!=null)exitFullscreen();else super.onBackPressed();}
    @Override protected void onStop(){super.onStop();if(!isInPictureInPictureMode())web.evaluateJavascript("window.pausePlayback && pausePlayback()",null);}
    @Override protected void onDestroy(){
        chat.close();
        if(chooser!=null)chooser.onReceiveValue(null);
        layout.removeView(web);web.destroy();super.onDestroy();
    }
}
