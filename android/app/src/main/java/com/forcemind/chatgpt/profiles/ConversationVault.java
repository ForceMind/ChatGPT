package com.forcemind.chatgpt.profiles;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.*;

/** One private store per Studio account. The Keystore wraps the random content
 * key once; titles, text, files, labels and checkpoints never enter SQLite as plaintext. */
final class ConversationVault implements AutoCloseable {
    private final SQLiteDatabase db;
    private final SecretKey key;
    private final String account;
    private final Context context;
    private static final int CHUNK=256*1024;
    static String encode(byte[] data){return java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(data);}
    static String hash(String value)throws Exception{return encode(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}
    static byte[] crypt(SecretKey key,String label,byte[] input,boolean encrypt)throws Exception{
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding");
        if(encrypt)cipher.init(Cipher.ENCRYPT_MODE,key);
        else {
            if(input.length<28)throw new GeneralSecurityException();
            cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,input,0,12));
        }
        cipher.updateAAD(label.getBytes(StandardCharsets.UTF_8));
        if(!encrypt)return cipher.doFinal(input,12,input.length-12);
        byte[] iv=cipher.getIV();
        if(iv.length!=12)throw new GeneralSecurityException();
        byte[] body=cipher.doFinal(input);
        byte[] out=Arrays.copyOf(iv,body.length+12);
        System.arraycopy(body,0,out,12,body.length);
        return out;
    }
    ConversationVault(Context app,String owner)throws Exception{
        this.context=app.getApplicationContext();this.account=owner;
        WorkspaceState.profile(owner);
        checkOwner();
        File file=new File(context.getNoBackupFilesDir(),"library-"+owner+".db");
        db=SQLiteDatabase.openDatabase(file.getPath(),null,SQLiteDatabase.CREATE_IF_NECESSARY,
                ignored->{throw new IllegalStateException("会话库损坏，已停止写入");});
        try{
            db.beginTransaction();
            try{
                String domain="library-v1/"+account;
                int version=db.getVersion();
                if(version!=0&&version!=1)throw new IOException();
                SecretKey wrapping=DevicePayloadKeys.libraryKey(context,owner,version==0);
                byte[] plain;
                if(version==0){
                    db.execSQL("CREATE TABLE vault(kind TEXT, k TEXT, part INTEGER, data BLOB NOT NULL, PRIMARY KEY(kind,k,part))");
                    plain=new byte[32];new SecureRandom().nextBytes(plain);
                    db.execSQL("INSERT INTO vault VALUES('key','key',0,?)",new Object[]{crypt(wrapping,domain,plain,true)});
                    db.setVersion(1);
                }else{
                    try(Cursor cursor=db.rawQuery("SELECT data FROM vault WHERE kind='key' AND k='key'",null)){
                        if(!cursor.moveToFirst())throw new GeneralSecurityException();
                        plain=crypt(wrapping,domain,cursor.getBlob(0),false);
                    }
                }
                key=new SecretKeySpec(plain,"AES");Arrays.fill(plain,(byte)0);
                db.setTransactionSuccessful();
            }finally{db.endTransaction();}
        }catch(Exception e){db.close();throw e;}
    }
    void checkOwner()throws Exception{
        if(Thread.currentThread().isInterrupted()||!WorkspaceFiles.read(context.getFilesDir()).activeAccount.equals(account))
            throw new IOException("请返回当前账号");
    }
    private byte[] load(String kind,String id)throws Exception{
        try(Cursor c=db.rawQuery("SELECT part,data FROM vault WHERE kind=? AND k=? ORDER BY part",new String[]{kind,id})){
            if(!c.moveToFirst())return null;
            ByteArrayOutputStream out=new ByteArrayOutputStream();
            int count=c.getCount();
            for(int i=0;i<count;i++){
                if(c.getInt(0)!=i)throw new IOException();
                out.write(crypt(key,kind+"/"+id+"/"+i+"/"+count,c.getBlob(1),false));c.moveToNext();
            }
            return out.toByteArray();
        }
    }
    private void put(String kind,String id,byte[] value)throws Exception{
        db.delete("vault","kind=? AND k=?",new String[]{kind,id});
        int count=(value.length+CHUNK-1)/CHUNK;
        for(int i=0;i<count;i++){
            byte[] bytes=Arrays.copyOfRange(value,i*CHUNK,Math.min(value.length,(i+1)*CHUNK));
            db.execSQL("INSERT INTO vault VALUES(?,?,?,?)",new Object[]{kind,id,i,crypt(key,kind+"/"+id+"/"+i+"/"+count,bytes,true)});
        }
    }
    private JSONObject get(String kind,String id)throws Exception{
        byte[] data=load(kind,id);
        return data==null?null:new JSONObject(new String(data,StandardCharsets.UTF_8));
    }
    private void set(String kind,String id,JSONObject row)throws Exception{put(kind,id,row.toString().getBytes(StandardCharsets.UTF_8));}
    private void save(JSONObject record)throws Exception{
        String id=record.getString("id");
        set("record",id,record);
        JSONObject summary=new JSONObject(record,new String[]{"id","title","space","tags","observed","updated","files","snippet"});
        set("summary",id,summary);
    }
    List<JSONObject> catalog()throws Exception{
        checkOwner();
        ArrayList<JSONObject> rows=new ArrayList<>();
        try(Cursor c=db.rawQuery("SELECT k FROM vault WHERE kind='summary' AND part=0",null)){
            while(c.moveToNext()){if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();rows.add(get("summary",c.getString(0)));}
        }
        rows.sort((a,b)->Long.compare(date(b),date(a)));
        return rows;
    }
    static long date(JSONObject c){return c.optLong("updated")==0?c.optLong("observed"):c.optLong("updated");}
    JSONObject read(String id)throws Exception{return get("record",id);}
    byte[] preview(String id,JSONObject file)throws Exception{
        checkOwner();
        String ref=file.optString("ref");
        if(ref.isEmpty()||!file.optBoolean("available"))throw new IOException();
        byte[] out=load("file",hash(id+"/"+ref));
        if(out==null)throw new IOException();
        return out;
    }
    JSONObject tag(String id,String label,boolean add)throws Exception{
        checkOwner();
        if(label.isEmpty()||label.length()>60)throw new IOException();
        db.beginTransaction();
        try{
            JSONObject c=read(id);JSONArray tags=c.getJSONArray("tags");
            for(int i=tags.length()-1;i>=0;i--)if(label.equals(tags.getString(i)))tags.remove(i);
            if(add){if(tags.length()>=50)throw new IOException();tags.put(label);}
            save(c);db.setTransactionSuccessful();return c;
        }finally{db.endTransaction();}
    }
    JSONObject latest()throws Exception{return get("task","latest");}
    JSONObject prepare(ConversationArchive input)throws Exception{
        checkOwner();
        JSONObject old=get("checkpoint",input.digest);
        if(old!=null&&old.optInt("cursor")<input.rows.size())return old;
        return new JSONObject().put("digest",input.digest).put("name",input.name).put("cursor",0)
                .put("total",input.rows.size()).put("added",0).put("skipped",0).put("failed",0)
                .put("missing",0).put("errors",new JSONArray());
    }
    private void checkpoint(JSONObject task)throws Exception{
        set("task","latest",task);set("checkpoint",task.getString("digest"),task);
    }
    void stop(JSONObject task,boolean cancel)throws Exception{
        checkOwner();db.beginTransaction();
        try{checkpoint(task.put("stage",cancel?"cancelled":"paused"));db.setTransactionSuccessful();}
        finally{db.endTransaction();}
    }
    private void issue(JSONObject job,String message)throws JSONException{
        JSONArray list=job.getJSONArray("errors");
        if(list.length()<50)list.put("第 "+job.getInt("cursor")+" 条记录"+message);
    }
    private static void count(JSONObject job,String key)throws JSONException{job.put(key,job.optInt(key)+1);}
    private void merge(ConversationArchive input,JSONObject task,JSONObject record)throws Exception{
        String id=record.getString("id");
        JSONObject before=read(id);
        if(before!=null&&!ConversationRecord.covers(before,record)){
            count(task,"skipped");issue(task,"较旧或内容冲突，已保留本地版本。");return;
        }
        JSONObject nodes=record.getJSONObject("nodes");
        boolean addedFile=false;
        String snippet="";
        int files=0;
        for(Iterator<String> it=nodes.keys();it.hasNext();){
            JSONObject node=nodes.getJSONObject(it.next());JSONArray items=node.getJSONArray("files");
            if(snippet.isEmpty()&&!node.optString("text").isEmpty()){
                String text=node.getString("text");snippet=text.substring(0,Math.min(100,text.length()));
            }
            for(int n=0;n<items.length();n++){
                files++;
                JSONObject file=items.getJSONObject(n);
                String ref=file.optString("ref"),fileId=hash(id+"/"+ref);
                ConversationArchive.Part part=input.attachments.get(ref);
                boolean found;
                try(Cursor c=db.rawQuery("SELECT 1 FROM vault WHERE kind='file' AND k=? LIMIT 1",new String[]{fileId})){found=c.moveToFirst();}
                if(!found&&part!=null&&part.offset>=0){
                    put("file",fileId,input.bytes(part));found=true;addedFile=true;
                }
                file.put("available",found);
                if(!found){
                    count(task,"missing");
                    file.put("reason",part!=null?"超过 8 MiB，未保存原件":ref.isEmpty()?"仅有来源引用":"导出包没有唯一匹配的原件");
                }
            }
        }
        if(before!=null){
            if(!addedFile&&before.optString("revision").equals(record.optString("revision"))){count(task,"skipped");return;}
            record.put("tags",before.getJSONArray("tags"));
        }
        save(record.put("files",files).put("snippet",snippet));
        count(task,"added");
    }
    JSONObject next(ConversationArchive input,JSONObject previous)throws Exception{
        checkOwner();
        int index=previous.getInt("cursor");
        if(!input.digest.equals(previous.getString("digest"))||index>=input.rows.size())throw new IOException();
        JSONObject task=new JSONObject(previous.toString()).put("cursor",index+1);
        JSONObject source=input.row(index),record=null;
        try{record=ConversationRecord.parse(source);}
        catch(JSONException malformed){count(task,"failed");issue(task,"缺少消息或分支结构异常。");}
        db.beginTransaction();
        try{
            if(record!=null)merge(input,task,record.put("revision",hash(source.toString())));
            task.put("stage",index+1==input.rows.size()?"done":"running");
            checkOwner();
            checkpoint(task);db.setTransactionSuccessful();
        }finally{db.endTransaction();}
        return task;
    }
    @Override public void close(){db.close();}
}
