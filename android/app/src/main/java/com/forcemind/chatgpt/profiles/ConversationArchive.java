package com.forcemind.chatgpt.profiles;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.util.JsonReader;
import android.util.JsonToken;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import java.util.zip.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import org.json.*;

/** A picker selection is inspected once. Until confirmation the only staging
 * file is unlinked, encrypted with a short-lived key and owned by this screen. */
final class ConversationArchive implements Closeable {
    static final int MIB=1024*1024, MAX_PREVIEW=8*MIB;
    private static final int LIMIT=1024*MIB;
    static final class Invalid extends IOException {
        Invalid(String message){super(message);}
    }
    static final class Part {
        final long offset;
        final int length;
        Part(long offset,int length){this.offset=offset;this.length=length;}
    }
    final List<Part> rows=new ArrayList<>();
    final Set<String> spaces=new TreeSet<>();
    final Map<String,Part> attachments=new HashMap<>();
    private final Set<String> seen=new HashSet<>();
    private final List<Integer> shards=new ArrayList<>();
    private final List<String> fingerprints=new ArrayList<>();
    private final RandomAccessFile cache;
    private final SecretKey secret;
    String name,digest;
    int parts;
    private long inputBytes, expanded, jsonBytes;
    private int entries, budget;

    ConversationArchive(Context context) throws Exception {
        KeyGenerator generator=KeyGenerator.getInstance("AES");
        generator.init(256);
        secret=generator.generateKey();
        File f=File.createTempFile("library-",".tmp",context.getCacheDir());
        cache=new RandomAccessFile(f,"rw");
        if(!f.delete()){cache.close();throw new IOException("暂存不可用");}
    }
    @Override public void close() throws IOException {cache.close();}
    private Part stage(byte[] data)throws Exception{
        long offset=cache.length();
        byte[] sealed=ConversationVault.crypt(secret,Long.toString(offset),data,true);
        cache.seek(offset);cache.write(sealed);
        return new Part(offset,sealed.length);
    }
    byte[] bytes(Part p)throws Exception{
        byte[] sealed=new byte[p.length];
        cache.seek(p.offset);cache.readFully(sealed);
        return ConversationVault.crypt(secret,Long.toString(p.offset),sealed,false);
    }
    JSONObject row(int i)throws Exception{
        return new JSONObject(new String(bytes(rows.get(i)),StandardCharsets.UTF_8));
    }
    static ConversationArchive inspect(Context context,List<Uri> uris)throws Exception{
        if(uris.isEmpty()||uris.size()>32||new HashSet<>(uris).size()!=uris.size())
            throw new Invalid("请一次选择 1 至 32 个不同的文件。");
        ContentResolver resolver=context.getContentResolver();
        ConversationArchive result=new ConversationArchive(context);
        try {
            for(Uri uri:uris){
                if(uri==null||!"content".equals(uri.getScheme()))throw new Invalid("请选择本地文件。");
                String name=null;
                try(Cursor c=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null&&c.moveToFirst())name=c.getString(0);
                }
                if(name==null || name.length()>512)throw new Invalid("无法核对文件名。");
                try(InputStream in=resolver.openInputStream(uri)){
                    if(in==null)throw new Invalid("无法读取所选文件。");
                    result.add(name,in);
                }
            }
            result.finish();
            return result;
        } catch(Exception e){result.close();throw e;}
    }
    private final class Bounded extends FilterInputStream {
        final boolean raw,json;
        long count;
        Bounded(InputStream stream,boolean raw,boolean json){super(stream);this.raw=raw;this.json=json;}
        private int track(int n)throws IOException{
            if(Thread.currentThread().isInterrupted())throw new InterruptedIOException();
            if(n<=0)return n;
            count+=n;
            if(raw && (inputBytes+=n)>LIMIT || !raw && (expanded+=n)>LIMIT)
                throw new Invalid("文件或解压后内容超过 1 GiB 上限。");
            if(json && ((jsonBytes+=n)>192L*MIB || count>64L*MIB))throw new Invalid("会话 JSON 超过容量上限。");
            return n;
        }
        @Override public int read()throws IOException{int b=super.read();if(b>=0)track(1);return b;}
        @Override public int read(byte[] b,int o,int l)throws IOException{return track(super.read(b,o,l));}
    }
    void add(String filename,InputStream source)throws Exception{
        String lower=filename.toLowerCase(Locale.ROOT);
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        DigestInputStream stream=new DigestInputStream(new BufferedInputStream(new Bounded(source,true,false)),md);
        if(lower.endsWith(".json"))parse(new Bounded(stream,false,true),lower);
        else if(lower.endsWith(".zip")){
            int before=parts;
            try(ZipInputStream zip=new ZipInputStream(stream)){
                for(ZipEntry e;(e=zip.getNextEntry())!=null;){
                    String full=e.getName();
                    if(++entries>20000||full.length()>1024||full.startsWith("/")||full.contains("\\")||
                            Arrays.asList(full.split("/")).contains("..")||!seen.add(full.toLowerCase(Locale.ROOT)))
                        throw new Invalid("ZIP 条目重复、过多或路径无效。");
                    String shortName=full.substring(full.lastIndexOf('/')+1);
                    if(!e.isDirectory()&&shortName.matches("(?i)conversations(?:[-_]\\d{1,6})?\\.json")){
                        parse(new Bounded(zip,false,true),shortName.toLowerCase(Locale.ROOT));
                    }else{
                        Bounded entry=new Bounded(zip,false,false);
                        ByteArrayOutputStream data=new ByteArrayOutputStream();
                        byte[] buf=new byte[32768];
                        for(int n;(n=entry.read(buf))!=-1;)if(entry.count<=MAX_PREVIEW)data.write(buf,0,n);
                        if(!e.isDirectory() && entry.count>0){
                            Part item=entry.count<=MAX_PREVIEW?stage(data.toByteArray()):new Part(-1,0);
                            Set<String> refs=new HashSet<>(Arrays.asList(full,shortName,shortName.replaceFirst("\\.[^.]+$","")));
                            java.util.regex.Matcher m=java.util.regex.Pattern.compile("^(file[-_][a-zA-Z0-9]+)(?:[-_.]|$)").matcher(shortName);
                            if(m.find())refs.add(m.group(1));
                            for(String ref:refs)if(!ref.isEmpty())attachments.put(ref,attachments.containsKey(ref)?null:item);
                        }
                    }
                    zip.closeEntry();
                }
                byte[] tail=new byte[8192];while(stream.read(tail)!=-1){ /* include central directory in fingerprint */ }
            }
            if(parts==before)throw new Invalid("ZIP 中未找到 conversations.json 或会话分片。");
        }else throw new Invalid("仅支持官方导出 ZIP 或 JSON 文件。");
        fingerprints.add(ConversationVault.encode(md.digest()));
        name=fingerprints.size()==1?filename:fingerprints.size()+" 个来源文件";
    }
    void finish()throws Exception{
        Collections.sort(shards);
        int first=shards.isEmpty()?0:shards.get(0);
        for(int i=0;i<shards.size();i++)if(first>1||shards.get(i)!=first+i)
            throw new Invalid("分片缺失或重复，请选择同一批次的全部分片。");
        if(rows.isEmpty())throw new Invalid("未找到会话记录。");
        digest=ConversationVault.hash(String.join(":",fingerprints));
    }
    private void parse(InputStream input,String filename)throws Exception{
        if(filename.matches("conversations[-_]\\d{1,6}\\.json"))
            shards.add(Integer.parseInt(filename.substring(14,filename.length()-5)));
        JsonReader r=new JsonReader(new InputStreamReader(input,StandardCharsets.UTF_8.newDecoder()));
        if(r.peek()==JsonToken.BEGIN_ARRAY)array(r);
        else {
            r.beginObject();
            JSONObject record=new JSONObject();
            budget=0;
            boolean envelope=false;
            while(r.hasNext()){
                String key=r.nextName();
                if(key.equals("conversations")&&r.peek()==JsonToken.BEGIN_ARRAY){array(r);envelope=true;}
                else if(envelope)r.skipValue();
                else record.put(key,read(r,1));
            }
            r.endObject();
            if(!envelope)save(record);
        }
        if(r.peek()!=JsonToken.END_DOCUMENT)throw new Invalid("会话 JSON 不完整。");
        parts++;
    }
    private void array(JsonReader r)throws Exception{
        r.beginArray();
        while(r.hasNext()){
            budget=0;
            Object obj=read(r,0);
            save(obj instanceof JSONObject?(JSONObject)obj:new JSONObject());
        }
        r.endArray();
    }
    private void save(JSONObject record)throws Exception{
        if(rows.size()>=30000)throw new Invalid("会话超过 30,000 条上限。");
        spaces.add(ConversationRecord.space(record));
        byte[] bytes=record.toString().getBytes(StandardCharsets.UTF_8);
        if(bytes.length>8*MIB)throw new Invalid("单条会话超过手机端 8 MiB 上限。");
        rows.add(stage(bytes));
    }
    private Object read(JsonReader r,int depth)throws Exception{
        if(depth>64 || ++budget>300000)throw new Invalid("单条会话结构过大。");
        switch(r.peek()){
            case BEGIN_OBJECT:
                JSONObject obj=new JSONObject();
                r.beginObject();
                while(r.hasNext()){String key=r.nextName();if(obj.has(key))throw new Invalid("JSON 字段重复。");obj.put(key,read(r,depth+1));}
                r.endObject();return obj;
            case BEGIN_ARRAY:
                JSONArray items=new JSONArray();r.beginArray();
                while(r.hasNext())items.put(read(r,depth+1));
                r.endArray();return items;
            case BOOLEAN:return r.nextBoolean();
            case NUMBER:return r.nextString();
            case STRING:return r.nextString();
            case NULL:r.nextNull();return JSONObject.NULL;
            default:throw new Invalid("请检查 JSON 文件。");
        }
    }
}
