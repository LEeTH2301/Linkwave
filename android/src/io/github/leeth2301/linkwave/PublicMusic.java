package io.github.leeth2301.linkwave;

import android.net.Uri;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

final class PublicMusic {
    private static final String YOUTUBE="https://www.youtube.com";
    private static final String AGENT="Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static String read(InputStream in,int limit) throws IOException {
        ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[8192];int n;
        while((n=in.read(buffer))!=-1){
            if(out.size()+n>limit)throw new IOException("응답이 너무 큽니다.");
            out.write(buffer,0,n);
        }
        return out.toString("UTF-8");
    }
    private static String fetch(String url,JSONObject body) throws Exception{
        HttpURLConnection conn=(HttpURLConnection)new URL(url).openConnection();
        try{
            conn.setConnectTimeout(6500);conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent",url.startsWith(YOUTUBE)?AGENT:"Linkwave/0.1.2 (Android; github.com/LEeTH2301/Linkwave)");
            conn.setRequestProperty("Accept-Language","ko,en;q=0.8");
            if(body!=null){
                conn.setRequestMethod("POST");conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type","application/json; charset=UTF-8");
                try(OutputStream out=conn.getOutputStream()){out.write(body.toString().getBytes(StandardCharsets.UTF_8));}
            }
            int status=conn.getResponseCode();
            if(status==404)throw new FileNotFoundException("검색 결과가 없습니다.");
            if(status<200 || status>=300)throw new IOException("요청 실패 (HTTP "+status+")");
            try(InputStream in=conn.getInputStream()){return read(in,10*1024*1024);}
        }finally{conn.disconnect();}
    }
    private static String field(Uri uri,String key,int limit){
        String value=uri.getQueryParameter(key);
        return value==null?"":value.substring(0,Math.min(value.length(),limit)).trim();
    }
    static String request(String path,Uri uri) throws Exception{
        if(path.equals("/api/title")){
            String id=field(uri,"id",32);
            if(!id.matches("[A-Za-z0-9_-]{11}"))throw new IOException("영상 ID를 확인하세요.");
            JSONObject data=new JSONObject(fetch(YOUTUBE+"/oembed?format=json&url="+Uri.encode(YOUTUBE+"/watch?v="+id),null));
            return new JSONObject().put("title",data.optString("title")).put("artist",data.optString("author_name")).toString();
        }
        if(path.equals("/api/lyrics")){
            String title=field(uri,"title",200),artist=field(uri,"artist",160);
            if(title.isEmpty())throw new IOException("곡 제목을 확인하세요.");
            return fetch("https://lrclib.net/api/search?track_name="+Uri.encode(title)+(artist.isEmpty()?"":"&artist_name="+Uri.encode(artist)),null);
        }
        if(path.equals("/api/recording") || path.equals("/api/vocalLyrics") || path.equals("/api/registered")){
            String id=field(uri,"id",32);
            if(!id.matches("[A-Za-z0-9_-]{11}"))throw new IOException("영상 ID를 확인하세요.");
            if(path.equals("/api/recording")){
                JSONObject song=recording(id);
                JSONArray langs=new JSONArray(),tracks=song.getJSONArray("tracks");
                for(int i=0;i<tracks.length();i++)langs.put(tracks.getJSONObject(i).getString("lang"));
                return new JSONObject(song,new String[]{"title","artist","description","duration"}).put("languages",langs).toString();
            }
            if(path.equals("/api/registered")){
                JSONArray tracks=recording(id).getJSONArray("tracks");
                for(int i=0;i<tracks.length();i++){
                    JSONObject track=tracks.getJSONObject(i);
                    if(!track.getString("lang").equals(field(uri,"lang",32)))continue;
                    String url=track.getString("url");
                    if(!url.startsWith(YOUTUBE+"/api/timedtext?"))break;
                    String body=fetch(url+"&fmt=json3",null).trim();
                    if(!body.startsWith("{"))break;
                    JSONObject caption=new JSONObject(body);
                    if(caption.optJSONArray("events")!=null)return new JSONObject().put("text",body).toString();
                }
                return "{}";
            }
            try{
                String byVideo=fetch("https://vocadb.net/api/songs/byPv?pvService=Youtube&pvId="+id+"&fields=Lyrics",null).trim();
                if(byVideo.isEmpty() || byVideo.equals("null"))return "[]";
                JSONObject song=new JSONObject(byVideo);
                JSONArray lyrics=song.optJSONArray("lyrics"),result=new JSONArray();
                if(lyrics!=null)for(int i=0;i<lyrics.length();i++){
                    JSONObject entry=lyrics.getJSONObject(i);
                    boolean original="Original".equals(entry.optString("translationType"));
                    JSONArray langs=entry.optJSONArray("cultureCodes");
                    boolean korean=false;
                    if(langs!=null)for(int j=0;j<langs.length();j++)if("ko".equals(langs.optString(j)))korean=true;
                    if((original||korean&&"Translation".equals(entry.optString("translationType")))&&!entry.optString("value").trim().isEmpty())
                        result.put(new JSONObject().put("text",entry.getString("value")).put("original",original).put("korean",korean));
                }
                return result.toString();
            }catch(FileNotFoundException e){return "[]";}
        }
        if(path.equals("/api/releases")){
            String term=field(uri,"term",200);
            if(term.isEmpty())throw new IOException("발매 정보를 조회할 아티스트가 없습니다.");
            JSONObject data=new JSONObject(fetch("https://itunes.apple.com/search?country=US&media=music&entity=song&limit=100&term="+Uri.encode(term),null));
            return data.getJSONArray("results").toString();
        }
        if(path.equals("/api/playlist")){
            String id=field(uri,"id",160);
            if(!id.matches("[A-Za-z0-9_-]{2,150}"))throw new IOException("재생목록 ID를 확인하세요.");
            return playlist(id).toString();
        }
        throw new IOException("지원하지 않는 요청입니다.");
    }
    private static JSONObject find(Object value,String key){
        if(value instanceof JSONObject){
            JSONObject obj=(JSONObject)value;
            if(obj.optJSONObject(key)!=null)return obj.optJSONObject(key);
            for(Iterator<String> it=obj.keys();it.hasNext();){JSONObject hit=find(obj.opt(it.next()),key);if(hit!=null)return hit;}
        }else if(value instanceof JSONArray){
            JSONArray arr=(JSONArray)value;
            for(int i=0;i<arr.length();i++){JSONObject hit=find(arr.opt(i),key);if(hit!=null)return hit;}
        }
        return null;
    }
    private static String label(JSONObject value){
        if(value==null)return "";
        if(value.has("simpleText"))return value.optString("simpleText");
        JSONArray runs=value.optJSONArray("runs");StringBuilder b=new StringBuilder();
        if(runs!=null)for(int i=0;i<runs.length();i++){JSONObject run=runs.optJSONObject(i);if(run!=null)b.append(run.optString("text"));}
        return b.toString();
    }
    private static JSONObject nested(JSONObject obj,String... path){
        for(String key:path){if(obj==null)return null;obj=obj.optJSONObject(key);}
        return obj;
    }
    private static final Map<String,JSONObject> recordings=new LinkedHashMap<>();
    private static JSONObject recording(String id) throws Exception{
        synchronized(recordings){
            JSONObject saved=recordings.get(id);
            if(saved!=null && saved.optLong("expires")>System.currentTimeMillis())return saved;
        }
        String html=fetch(YOUTUBE+"/watch?v="+id+"&hl=en",null);
        Matcher marker=Pattern.compile("(?:var\\s+ytInitialPlayerResponse|window\\[[\"']ytInitialPlayerResponse[\"']\\])\\s*=\\s*").matcher(html);
        if(!marker.find())throw new IOException("유튜브의 곡 정보를 확인할 수 없습니다.");
        JSONObject player=(JSONObject)new JSONTokener(html.substring(marker.end())).nextValue();
        JSONObject video=player.optJSONObject("videoDetails");
        if(video==null||!id.equals(video.optString("videoId")))throw new IOException("유튜브의 곡 정보를 확인할 수 없습니다.");
        JSONArray tracks=new JSONArray();JSONObject listing=nested(player,"captions","playerCaptionsTracklistRenderer");
        JSONArray available=listing==null?null:listing.optJSONArray("captionTracks");
        if(available!=null)for(int i=0;i<available.length();i++){
            JSONObject c=available.getJSONObject(i);
            if("asr".equals(c.optString("kind"))||c.optString("vssId").startsWith("a."))continue;
            if(c.optString("baseUrl").startsWith(YOUTUBE+"/api/timedtext?"))
                tracks.put(new JSONObject().put("lang",c.optString("languageCode")).put("url",c.getString("baseUrl")));
        }
        JSONObject result=new JSONObject().put("title",video.optString("title")).put("artist",video.optString("author"))
            .put("duration",video.optInt("lengthSeconds")).put("description",video.optString("shortDescription"))
            .put("tracks",tracks).put("expires",System.currentTimeMillis()+10*60*1000L);
        synchronized(recordings){
            if(recordings.size()>=24)recordings.remove(recordings.keySet().iterator().next());
            recordings.put(id,result);
        }
        return result;
    }
    private static void collectPage(JSONArray page,String id,JSONArray result,Set<String> next) throws JSONException{
        for(int i=0;i<page.length();i++){
            JSONObject entry=page.optJSONObject(i);if(entry==null)continue;
            JSONObject rich=entry.optJSONObject("richItemRenderer");
            if(rich!=null && rich.optJSONObject("content")!=null)entry=rich.getJSONObject("content");
            JSONObject section=entry.optJSONObject("itemSectionRenderer");
            if(section!=null && section.optJSONArray("contents")!=null){
                collectPage(section.getJSONArray("contents"),id,result,next);continue;
            }
            JSONObject v=entry.optJSONObject("playlistVideoRenderer");
            if(v!=null && v.optBoolean("isPlayable",true) && v.optString("videoId").matches("[A-Za-z0-9_-]{11}")){
                result.put(new JSONObject().put("id",v.getString("videoId")).put("title",label(v.optJSONObject("title")))
                        .put("artist",label(v.optJSONObject("shortBylineText"))).put("duration",v.optInt("lengthSeconds",0)));
            }
            JSONObject card=entry.optJSONObject("lockupViewModel");
            if(card!=null && "LOCKUP_CONTENT_TYPE_VIDEO".equals(card.optString("contentType"))){
                JSONObject watch=find(nested(card,"rendererContext","commandContext","onTap"),"watchEndpoint");
                JSONObject meta=nested(card,"metadata","lockupMetadataViewModel");
                String video=card.optString("contentId");
                if(watch!=null && id.equals(watch.optString("playlistId")) && video.matches("[A-Za-z0-9_-]{11}") &&
                        video.equals(watch.optString("videoId")) && meta!=null && meta.optJSONObject("title")!=null){
                    String artist="";
                    JSONObject content=nested(meta,"metadata","contentMetadataViewModel");
                    JSONArray rows=content==null?null:content.optJSONArray("metadataRows");
                    JSONObject row=rows==null?null:rows.optJSONObject(0);
                    JSONArray parts=row==null?null:row.optJSONArray("metadataParts");
                    JSONObject credit=parts==null?null:nested(parts.optJSONObject(0),"text");
                    if(credit!=null)artist=credit.optString("content");
                    result.put(new JSONObject().put("id",video).put("title",meta.getJSONObject("title").optString("content",video)).put("artist",artist));
                }
            }
            JSONObject command=find(entry.opt("continuationItemRenderer"),"continuationCommand");
            if(command!=null && !command.optString("token").isEmpty())next.add(command.getString("token"));
        }
    }
    private static JSONArray playlist(String id) throws Exception{
        String html=fetch(YOUTUBE+"/playlist?list="+id+"&hl=en",null);
        Matcher marker=Pattern.compile("(?:var\\s+ytInitialData|window\\[[\"']ytInitialData[\"']\\])\\s*=\\s*").matcher(html);
        if(!marker.find())throw new IOException("유튜브 재생목록을 읽을 수 없습니다. 공개 상태를 확인하세요.");
        JSONObject data=(JSONObject)new JSONTokener(html.substring(marker.end())).nextValue();
        JSONObject listing=find(data.opt("contents"),"playlistVideoListRenderer");
        if(listing==null)listing=find(data.opt("contents"),"sectionListRenderer");
        if(listing==null)listing=find(data.opt("contents"),"richGridRenderer");
        if(listing==null)throw new IOException("공개 영상이 있는 재생목록인지 확인하세요.");
        JSONArray page=listing.getJSONArray("contents"),result=new JSONArray();
        Set<String> cursors=new HashSet<>();
        Matcher ver=Pattern.compile("\"INNERTUBE_CLIENT_VERSION\"\\s*:\\s*\"([^\"]+)\"").matcher(html);
        String version=ver.find()?ver.group(1):"";
        while(page!=null){
            Set<String> tokens=new LinkedHashSet<>();
            collectPage(page,id,result,tokens);
            if(tokens.isEmpty())break;
            if(tokens.size()>1)throw new IOException("재생목록의 다음 페이지를 구분할 수 없습니다.");
            String next=tokens.iterator().next();
            if(version.isEmpty() || !cursors.add(next))throw new IOException("재생목록의 다음 페이지를 확인할 수 없습니다.");
            JSONObject client=new JSONObject().put("clientName","WEB").put("clientVersion",version).put("hl","en");
            JSONObject body=new JSONObject().put("context",new JSONObject().put("client",client)).put("continuation",next);
            JSONObject more=find(new JSONObject(fetch(YOUTUBE+"/youtubei/v1/browse?prettyPrint=false",body)),"appendContinuationItemsAction");
            if(more==null || (page=more.optJSONArray("continuationItems"))==null)throw new IOException("재생목록을 끝까지 가져오지 못했습니다. 다시 시도하세요.");
        }
        if(result.length()==0)throw new IOException("추가할 수 있는 공개 영상이 없습니다.");
        return result;
    }
    private PublicMusic(){}
}
