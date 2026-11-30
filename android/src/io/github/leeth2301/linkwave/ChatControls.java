package io.github.leeth2301.linkwave;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.webkit.WebView;
import android.widget.*;
import org.json.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.*;

final class ChatControls {
    private final Activity activity;
    private final WebView web;
    private final ChatAccount account;
    private final SharedPreferences settings;
    private final ExecutorService worker=Executors.newSingleThreadExecutor();
    private boolean busy,closed,loggingIn;
    ChatControls(Activity activity,WebView web){
        this.activity=activity;this.web=web;account=new ChatAccount(activity);
        settings=activity.getSharedPreferences("chat-options",Context.MODE_PRIVATE);
    }
    interface Work<T>{T run() throws Exception;}
    interface Result<T>{void show(T result);}
    private void ui(Runnable action){activity.runOnUiThread(()->{if(!closed&&!activity.isFinishing())action.run();});}
    private void status(String message){web.evaluateJavascript("chatStatus("+JSONObject.quote(message)+")",null);}
    private void usage(){activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://chatgpt.com/settings/usage")));}
    private <T> void run(String message,Work<T> work,Result<T> result){
        if(busy){status("진행 중인 ChatGPT 작업을 마친 후 다시 선택하세요.");return;}
        busy=true;status(message);
        worker.execute(()->{
            try{T value=work.run();ui(()->{busy=false;status("");result.show(value);});}
            catch(Exception e){ui(()->{
                busy=false;loggingIn=false;String detail=e instanceof IOException && e.getMessage()!=null?e.getMessage():"응답을 확인할 수 없습니다. 계정 연결과 인터넷 상태를 확인하세요.";
                if(e instanceof java.net.SocketException && ((java.net.SocketException)e).getMessage()!=null && e.getMessage().toLowerCase(Locale.ROOT).contains("closed"))detail="계정 연결을 취소했습니다.";
                status(detail);
                if(detail.contains("(429)"))new AlertDialog.Builder(activity).setMessage(detail).setPositiveButton("사용량 관리",(d,w)->usage()).setNegativeButton("닫기",null).show();
            });}
        });
    }
    void settings(){
        if(loggingIn){
            new AlertDialog.Builder(activity).setMessage("브라우저에서 ChatGPT 연결을 기다리고 있습니다.").setPositiveButton("계속 기다리기",null)
                .setNegativeButton("로그인 취소",(d,w)->account.cancelLogin()).show();return;
        }
        run("계정 확인 중…",account::session,s->accountDialog(s,null));
    }
    private void accountDialog(JSONObject s,Runnable next){
        boolean connected=s.has("client"),allowed=ChatAccount.permitted(s);
        AlertDialog.Builder dialog=new AlertDialog.Builder(activity).setTitle("ChatGPT 계정");
        if(connected){
            dialog.setTitle(s.optString("email","ChatGPT")+"\n"+(allowed?"ChatGPT 플랜 사용 중":"플랜 권한 승인 필요"));
            dialog.setItems(new String[]{allowed?"계정 다시 연결":"플랜 사용 승인","사용량 관리","이 기기에서 연결 해제"},(d,choice)->{
                if(choice==0)login(next);else if(choice==1)usage();else disconnect();
            });
        }else dialog.setMessage("Linkwave에서 선택한 가사를 한국어로 번역할 때 본인의 ChatGPT 플랜 또는 크레딧을 사용합니다.")
                    .setPositiveButton("ChatGPT로 계속하기",(d,w)->login(next));
        dialog.setNegativeButton("닫기",null).show();
    }
    private void login(Runnable next){
        loggingIn=true;
        run("브라우저에서 ChatGPT 연결을 승인한 뒤 Linkwave로 돌아오세요.",()->{
            account.signIn(url->{
                FutureTask<Void> launch=new FutureTask<>(()->{activity.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(url)));return null;});
                activity.runOnUiThread(launch);launch.get();
            });return account.session();
        },s->{
            loggingIn=false;
            if(!ChatAccount.permitted(s)){accountDialog(s,next);return;}
            Runnable resume=()->{if(next!=null)next.run();else status("ChatGPT 플랜이 연결되었습니다.");};
            if(settings.getBoolean("welcomed",false)){resume.run();return;}
            new AlertDialog.Builder(activity).setTitle("ChatGPT 플랜이 연결되었습니다")
                .setMessage("선택한 가사의 번역은 본인 플랜의 사용량에 반영됩니다. 계정 메뉴에서 사용량을 확인할 수 있습니다.")
                .setPositiveButton("확인",(d,w)->{settings.edit().putBoolean("welcomed",true).apply();resume.run();}).show();
        });
    }
    private void disconnect(){run("계정 연결 해제 중…",()->{account.signOut();return true;},v->status("ChatGPT 계정 연결을 해제했습니다."));}
    void translate(){
        if(busy){status("진행 중인 ChatGPT 작업을 마친 후 다시 선택하세요.");return;}
        web.evaluateJavascript("translationPayload()",raw->{
            if(closed||raw==null||raw.equals("null"))return;
            try{
                if(raw.length()>512000)throw new JSONException("가사가 너무 깁니다.");
                JSONObject job=new JSONObject(raw);JSONArray rows=job.getJSONArray("rows");
                if(rows.length()==0||rows.length()>2000){status("번역할 가사 줄 수를 확인하세요.");return;}
                run("ChatGPT 모델 확인 중…",()->{
                    JSONObject session=account.session();
                    return ChatAccount.permitted(session)?ChatTranslation.models(account):Collections.<JSONObject>emptyList();
                },catalog->{
                    if(catalog.isEmpty()){run("계정 확인 중…",account::session,s->accountDialog(s,this::translate));return;}
                    choose(job,catalog);
                });
            }catch(JSONException e){status("현재 가사를 번역 요청으로 읽을 수 없습니다.");}
        });
    }
    private void choose(JSONObject job,List<JSONObject> catalog){
        JSONArray rows=job.optJSONArray("rows");String[] labels=new String[catalog.size()];
        String last=settings.getString("model","");int selected=0;
        for(int i=0;i<catalog.size();i++){JSONObject m=catalog.get(i);labels[i]=m.optString("display_name",m.optString("slug"));if(last.equals(m.optString("slug")))selected=i;}
        int pad=(int)(20*activity.getResources().getDisplayMetrics().density);
        LinearLayout panel=new LinearLayout(activity);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(pad,pad/2,pad,0);
        TextView info=new TextView(activity);
        info.setText(job.optString("title")+"\n선택한 가사 "+rows.length()+"줄을 ChatGPT에 보내 한국어로 번역합니다.\n\n"+rows.optJSONObject(0).optString("text")+"\n\n본인 ChatGPT 플랜 사용 · 번역 모델");
        info.setMaxLines(9);panel.addView(info);
        Spinner models=new Spinner(activity);ArrayAdapter<String> names=new ArrayAdapter<>(activity,android.R.layout.simple_spinner_dropdown_item,labels);
        models.setAdapter(names);models.setSelection(selected);panel.addView(models);
        new AlertDialog.Builder(activity).setTitle("가사 번역").setView(panel).setNegativeButton("취소",null).setNeutralButton("사용량 관리",(d,w)->usage())
            .setPositiveButton("번역하기",(d,w)->{
                String model=catalog.get(models.getSelectedItemPosition()).optString("slug");
                String ticket=job.optString("ticket");settings.edit().putString("model",model).apply();
                web.evaluateJavascript("translationIsCurrent("+JSONObject.quote(ticket)+")",valid->{
                    if(closed)return;
                    if(!"true".equals(valid)){status("선택한 가사가 바뀌었습니다. 현재 가사에서 다시 선택하세요.");return;}
                    run("ChatGPT로 가사 번역 중…",()->ChatTranslation.translate(account,model,rows,(done,total)->ui(()->status("가사 번역 중 · "+done+"/"+total+"줄"))),
                        translated->web.evaluateJavascript("applyChatTranslation("+JSONObject.quote(ticket)+","+translated+","+JSONObject.quote(model)+")",null));
                });
            }).show();
    }
    void close(){closed=true;account.close();worker.shutdownNow();}
}
