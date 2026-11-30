package io.github.leeth2301.linkwave;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import org.json.*;
import java.io.*;
import java.math.BigInteger;
import java.net.*;
import java.security.*;
import java.security.spec.RSAPublicKeySpec;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import static java.nio.charset.StandardCharsets.*;

final class ChatAccount {
    static final String AUTH="https://auth.openai.com", API="https://api.openai.com/v1";
    private static final String PLAN="chatgpt.tokens.use.direct", KEY="linkwave.chatgpt.v1";
    private final SharedPreferences prefs;
    private volatile ServerSocket listener;
    private volatile boolean closed;
    ChatAccount(Context context){prefs=context.getSharedPreferences("chat-account",Context.MODE_PRIVATE);}

    static IOException problem(String text){return new IOException(text);}
    private static long now(){return System.currentTimeMillis()/1000;}
    private static String encode(byte[] data){return Base64.getUrlEncoder().withoutPadding().encodeToString(data);}
    private static byte[] decode(String s){return Base64.getUrlDecoder().decode(s);}
    private static String random(){byte[] bytes=new byte[32];new SecureRandom().nextBytes(bytes);return encode(bytes);}

    private Key key() throws Exception {
        KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);
        if(ks.containsAlias(KEY))return ks.getKey(KEY,null);
        KeyGenerator gen=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        gen.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
        return gen.generateKey();
    }
    JSONObject session() throws Exception {
        String blob=prefs.getString("session",null);
        if(blob==null)return new JSONObject();
        String[] fields=blob.split("\\.",2);
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,decode(fields[0])));
        return new JSONObject(new String(cipher.doFinal(decode(fields[1])),UTF_8));
    }
    private void save(JSONObject session) throws Exception {
        if(closed)throw problem("계정 연결을 중단했습니다.");
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");cipher.init(Cipher.ENCRYPT_MODE,key());
        String blob=encode(cipher.getIV())+"."+encode(cipher.doFinal(session.toString().getBytes(UTF_8)));
        if(!prefs.edit().putString("session",blob).commit())throw problem("계정 연결을 기기에 저장할 수 없습니다.");
    }
    static boolean permitted(JSONObject session){return Arrays.asList(session.optString("scope").split(" ")).contains(PLAN);}
    static HttpURLConnection request(String url,String token,String type,String body) throws Exception {
        URL target=new URL(url);
        if(!"https".equals(target.getProtocol()) || target.getPort()!=-1 ||
           !("auth.openai.com".equals(target.getHost()) || "api.openai.com".equals(target.getHost())) ||
           (token!=null && !"api.openai.com".equals(target.getHost())))throw problem("계정 서비스 주소가 잘못되었습니다.");
        HttpURLConnection c=(HttpURLConnection)target.openConnection();
        try{
            c.setInstanceFollowRedirects(false);c.setConnectTimeout(15000);c.setReadTimeout(90000);
            c.setUseCaches(false);
            if(token!=null)c.setRequestProperty("Authorization","Bearer "+token);
            if(body!=null){
                c.setRequestMethod("POST");c.setDoOutput(true);c.setRequestProperty("Content-Type",type);
                if(url.equals(API+"/responses"))c.setRequestProperty("Accept","text/event-stream");
                try(OutputStream out=c.getOutputStream()){out.write(body.getBytes(UTF_8));}
            }
            int status=c.getResponseCode();
            if(status<200 || status>=300){
                if(status==429)throw problem("ChatGPT가 요청을 제한했습니다 (429). 사용량을 확인하고 잠시 뒤 다시 시도하세요.");
                if(status==401 || status==403 || url.endsWith("/oauth/token") && status==400)
                    throw problem("ChatGPT 계정 승인과 플랜 사용 권한을 확인하고 다시 연결하세요 ("+status+").");
                throw problem("ChatGPT 요청이 실패했습니다 ("+status+").");
            }
            return c;
        }catch(Exception e){c.disconnect();throw e;}
    }
    static JSONObject json(String url,String token,String form) throws Exception {
        HttpURLConnection c=request(url,token,"application/x-www-form-urlencoded",form);
        try(InputStream in=c.getInputStream()){return new JSONObject(PublicMusic.read(in,2*1024*1024));}
        finally{c.disconnect();}
    }
    static String fields(String... pairs) throws Exception {
        StringJoiner joiner=new StringJoiner("&");
        for(int i=0;i<pairs.length;i+=2)joiner.add(URLEncoder.encode(pairs[i],"UTF-8")+"="+URLEncoder.encode(pairs[i+1],"UTF-8"));
        return joiner.toString();
    }
    interface Browser {void open(String url) throws Exception;}
    void signIn(Browser browser) throws Exception {
        JSONObject prior=session();
        String client=prior.optString("client"),host=prefs.getString("host",null);
        if(host==null){host="urn:uuid:"+UUID.randomUUID();if(!prefs.edit().putString("host",host).commit())throw problem("기기 등록 실패");}
        String state=random(),nonce=random(),verifier=random();
        try(ServerSocket socket=new ServerSocket(0,8,InetAddress.getByName("127.0.0.1"))){
            listener=socket;if(closed)throw problem("로그인이 취소되었습니다.");
            String authority="127.0.0.1:"+socket.getLocalPort(),redirect="http://"+authority+"/auth/callback";
            String query=fields("response_type","code","client_id",client.isEmpty()?"dynamic_agent_client":client,
                "ext_agent_host_id",host,"redirect_uri",redirect,"resource",API,"scope","openid profile email offline_access resource.invoke "+PLAN,
                "nonce",nonce,"state",state,"code_challenge_method","S256","code_challenge",encode(MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(US_ASCII))));
            browser.open(AUTH+"/api/accounts/authorize?"+query+"&"+(client.isEmpty()?fields("agent_name_hint","Linkwave"):fields("prompt","consent","login_hint",prior.optString("email"))));
            Uri result=callback(socket,authority,state);
            if(result.getQueryParameter("error")!=null)throw problem("ChatGPT 계정 연결이 승인되지 않았습니다.");
            String issued=result.getQueryParameter("client_id"),code=result.getQueryParameter("code");
            if(issued==null)issued=client;
            if(issued.isEmpty()||issued.equals("dynamic_agent_client")||!client.isEmpty()&&!client.equals(issued)||code==null||code.isEmpty())
                throw problem("계정 등록 응답을 확인할 수 없습니다.");
            JSONObject tokens=json(AUTH+"/api/accounts/oauth/token",null,fields("grant_type","authorization_code","client_id",issued,"code",code,"code_verifier",verifier,"redirect_uri",redirect,"resource",API));
            JSONObject claims=identity(tokens.getString("id_token"),issued,nonce,json(AUTH+"/.well-known/jwks.json",null,null));
            if(!client.isEmpty()&&!prior.getString("sub").equals(claims.getString("sub")))throw problem("등록된 계정과 일치하지 않습니다.");
            JSONObject next=new JSONObject().put("client",issued).put("sub",claims.getString("sub")).put("email",claims.optString("email","ChatGPT"));
            save(credentials(next,tokens));
        }finally{listener=null;}
    }
    static Uri callback(ServerSocket socket,String authority,String state) throws Exception {
        long end=android.os.SystemClock.elapsedRealtime()+300000;
        for(;;){
            long left=end-android.os.SystemClock.elapsedRealtime();
            if(left<=0)throw problem("로그인 시간이 지났습니다. 다시 연결하세요.");
            socket.setSoTimeout((int)left);
            try(Socket peer=socket.accept()){
                peer.setSoTimeout(2000);
                BufferedInputStream in=new BufferedInputStream(peer.getInputStream());
                ByteArrayOutputStream raw=new ByteArrayOutputStream();int tail=0,b;
                long deadline=android.os.SystemClock.elapsedRealtime()+3000;
                while(raw.size()<16384 && android.os.SystemClock.elapsedRealtime()<deadline && (b=in.read())>=0){
                    raw.write(b);tail=tail<<8|b;if(tail==0x0d0a0d0a)break;
                }
                if(tail!=0x0d0a0d0a)continue;
                String[] headers=raw.toString("US-ASCII").split("\r\n");
                String[] line=headers[0].split(" ");
                if(line.length!=3||!line[0].equals("GET")||!line[1].startsWith("/auth/callback?"))continue;
                if(!Arrays.stream(headers).anyMatch(h->h.equalsIgnoreCase("Host: "+authority)))continue;
                Uri uri=Uri.parse("http://"+authority+line[1]);
                if(!state.equals(uri.getQueryParameter("state")))continue;
                peer.getOutputStream().write(("HTTP/1.1 200 OK\r\nContent-Type: text/plain; charset=utf-8\r\nCache-Control: no-store\r\nConnection: close\r\n\r\nLinkwave로 돌아가 연결 결과를 확인하세요.").getBytes(UTF_8));
                return uri;
            }catch(SocketTimeoutException e){if(android.os.SystemClock.elapsedRealtime()>=end)throw problem("로그인 시간이 지났습니다. 다시 연결하세요.");}
        }
    }
    static JSONObject identity(String jwt,String client,String nonce,JSONObject jwks) throws Exception {
        String[] p=jwt.split("\\.");if(p.length!=3)throw problem("로그인 서명을 확인할 수 없습니다.");
        JSONObject header=new JSONObject(new String(decode(p[0]),UTF_8));
        JSONArray keys=jwks.getJSONArray("keys");JSONObject key=null;
        for(int i=0;i<keys.length();i++){JSONObject k=keys.getJSONObject(i);
            if(k.optString("kid").equals(header.getString("kid"))&&k.optString("kty").equals("RSA")){key=k;break;}}
        if(key==null||!"RS256".equals(header.optString("alg")))throw problem("지원하지 않는 로그인 서명입니다.");
        PublicKey pub=KeyFactory.getInstance("RSA").generatePublic(new RSAPublicKeySpec(new BigInteger(1,decode(key.getString("n"))),new BigInteger(1,decode(key.getString("e")))));
        Signature sig=Signature.getInstance("SHA256withRSA");sig.initVerify(pub);sig.update((p[0]+"."+p[1]).getBytes(US_ASCII));
        if(!sig.verify(decode(p[2])))throw problem("로그인 서명이 유효하지 않습니다.");
        JSONObject c=new JSONObject(new String(decode(p[1]),UTF_8));
        boolean audience=client.equals(c.opt("aud"));JSONArray audiences=c.optJSONArray("aud");
        if(audiences!=null)for(int i=0;i<audiences.length();i++)audience|=client.equals(audiences.opt(i));
        if(!audience||!client.equals(c.optString("azp",client))||!AUTH.equals(c.optString("iss"))||!nonce.equals(c.optString("nonce"))||
           c.optString("sub").isEmpty()||c.optLong("exp")<=now()||c.optLong("nbf")>now()+30)throw problem("로그인 정보가 유효하지 않거나 만료되었습니다.");
        return c;
    }
    private static JSONObject credentials(JSONObject s,JSONObject t) throws Exception {
        s.put("scope",t.optString("scope",s.optString("scope","openid")));
        s.put("refresh",t.optString("refresh_token",s.optString("refresh")));
        s.put("access",permitted(s)?t.getString("access_token"):"").put("expires",now()+t.optLong("expires_in"));
        if(permitted(s)&&(!"Bearer".equalsIgnoreCase(t.optString("token_type"))||s.getString("access").isEmpty()||s.getString("refresh").isEmpty()))
            throw problem("플랜 인증 정보가 누락되었습니다.");
        return s;
    }
    String token() throws Exception {
        JSONObject s=session();if(!permitted(s))throw problem("계정 연결에서 ChatGPT 플랜 사용을 허용하세요.");
        if(s.getLong("expires")<=now()+60){
            credentials(s,json(AUTH+"/api/accounts/oauth/token",null,fields("grant_type","refresh_token","client_id",s.getString("client"),"refresh_token",s.getString("refresh"),"resource",API)));
            save(s);if(!permitted(s))throw problem("ChatGPT 플랜 권한을 다시 승인하세요.");
        }
        return s.getString("access");
    }
    void signOut() throws Exception {
        JSONObject s=session();if(!prefs.edit().remove("session").commit())throw problem("기기의 계정 연결을 해제할 수 없습니다.");
        if(s.optString("refresh").isEmpty())return;
        try{
            String endpoint=json(AUTH+"/.well-known/openid-configuration",null,null).getString("revocation_endpoint");
            if(!endpoint.startsWith(AUTH+"/"))throw problem("계정 연결 해제 주소가 잘못되었습니다.");
            HttpURLConnection c=request(endpoint,null,"application/x-www-form-urlencoded",fields("client_id",s.getString("client"),"token",s.getString("refresh"),"token_type_hint","refresh_token"));c.disconnect();
        }catch(Exception e){throw problem("이 기기에서 연결을 해제했습니다. 서버 측 권한은 ChatGPT 설정에서 확인하세요.");}
    }
    void cancelLogin(){ServerSocket s=listener;if(s!=null)try{s.close();}catch(IOException ignored){}}
    void close(){closed=true;cancelLogin();}
}
