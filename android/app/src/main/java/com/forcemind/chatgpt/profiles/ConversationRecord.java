package com.forcemind.chatgpt.profiles;

import java.util.*;
import org.json.*;

/** A local read-only tree. Node IDs, never display order, identify branches. */
final class ConversationRecord {
    static String str(JSONObject o,String key){
        return o!=null && o.opt(key) instanceof String ? o.optString(key).trim():"";
    }
    static String space(JSONObject o){
        String s=str(o,"workspace_id");
        if(s.isEmpty())s=str(o.optJSONObject("workspace"),"id");
        return s.isEmpty()||s.length()>200?"工作区未标明":s;
    }
    private static long time(JSONObject o,String key,String alternate){
        String t=str(o,key);if(t.isEmpty())t=str(o,alternate);
        try{if(t.contains("T"))return java.time.Instant.parse(t).toEpochMilli();}catch(Exception ignored){}
        double n=o.optDouble(key,o.optDouble(alternate,0));
        return n>0 && n<8.64e15?Math.round(n<1e11?n*1000:n):0;
    }
    private static void file(Map<String,JSONObject> files,JSONObject v)throws JSONException{
        if(v==null)return;
        String ref="";
        for(String k:new String[]{"asset_pointer","file_id","id","url"})if(!(ref=str(v,k)).isEmpty())break;
        ref=ref.replaceFirst("^(file-service://|sediment://|sandbox:/mnt/data/)","");
        String name=str(v,"name");if(name.isEmpty())name=str(v,"filename");
        if(name.isEmpty()&&ref.isEmpty())return;
        if(ref.contains("://")||ref.length()>1024||ref.contains("\\"))ref="";
        if(name.isEmpty())name=ref.isEmpty()?"未命名附件":ref;
        name=name.substring(name.lastIndexOf('/')+1);
        String mime=str(v,"mime_type");if(mime.isEmpty())mime=str(v,"mimeType");
        files.putIfAbsent(ref.isEmpty()?"name:"+name:"id:"+ref,new JSONObject()
                .put("name",name.substring(0,Math.min(260,name.length()))).put("mime",mime).put("ref",ref));
    }
    private static JSONObject node(String id,String parent,JSONObject msg)throws JSONException{
        if(msg==null)msg=new JSONObject();
        String role=str(msg.optJSONObject("author"),"role");if(role.isEmpty())role=str(msg,"role");
        Map<String,JSONObject> files=new LinkedHashMap<>();
        for(JSONObject source:new JSONObject[]{msg,msg.optJSONObject("metadata")}){
            JSONArray list=source==null?null:source.optJSONArray("attachments");
            if(list!=null)for(int i=0;i<list.length();i++)file(files,list.optJSONObject(i));
        }
        Object content=msg.opt("content");
        JSONObject object=msg.optJSONObject("content");
        JSONArray parts=object==null?msg.optJSONArray("content"):object.optJSONArray("parts");
        List<String> lines=new ArrayList<>();
        if(parts!=null){
            for(int i=0;i<parts.length();i++){
                Object item=parts.opt(i);JSONObject part=parts.optJSONObject(i);
                if(item instanceof String)lines.add((String)item);
                else if(part!=null&&(part.has("asset_pointer")||part.has("file_id")||"file".equals(str(part,"type"))))file(files,part);
                else if(part!=null&&part.opt("text") instanceof String)lines.add(part.optString("text"));
                else lines.add("[此内容类型暂不可阅读]");
            }
        }else if(content instanceof String)lines.add((String)content);
        else if(object!=null&&object.opt("text") instanceof String)lines.add(object.optString("text"));
        else if(content!=null&&content!=JSONObject.NULL)lines.add("[此内容类型暂不可阅读]");
        return new JSONObject().put("id",id).put("parent",parent).put("role",role)
                .put("time",time(msg,"create_time","created_at")).put("text",String.join("\n\n",lines))
                .put("files",new JSONArray(files.values()));
    }
    static JSONObject parse(JSONObject in)throws Exception{
        String remote=str(in,"conversation_id");if(remote.isEmpty())remote=str(in,"id");
        String title=str(in,"title"),workspace=space(in);
        String id=ConversationVault.hash(new JSONArray().put(workspace).put(remote.isEmpty()?ConversationVault.hash(in.toString()):remote).toString());
        JSONObject map=in.optJSONObject("mapping"),nodes=new JSONObject();
        JSONArray flat=in.optJSONArray("messages");
        Set<String> issues=new LinkedHashSet<>();
        if(map!=null&&map.length()>0){
            Map<String,String> inferred=new HashMap<>();
            for(Iterator<String> it=map.keys();it.hasNext();){
                String key=it.next();JSONArray children=map.getJSONObject(key).optJSONArray("children");
                if(children!=null)for(int i=0;i<children.length();i++){
                    String child=children.optString(i,"");
                    String prior=inferred.put(child,key);
                    if(prior!=null&&!prior.equals(key)){issues.add("部分父消息冲突");inferred.put(child,"");}
                }
            }
            for(Iterator<String> it=map.keys();it.hasNext();){
                String key=it.next();JSONObject raw=map.getJSONObject(key);
                if(key.isEmpty())throw new JSONException("消息编号为空");
                nodes.put(key,node(key,raw.has("parent")?str(raw,"parent"):inferred.getOrDefault(key,""),raw.optJSONObject("message")));
            }
        }else if(flat!=null){
            String previous="";
            for(int i=0;i<flat.length();i++){
                JSONObject msg=flat.getJSONObject(i);String key=str(msg,"id");
                if(key.isEmpty())key="local-message-"+i;
                if(nodes.has(key))throw new JSONException("消息编号重复");
                nodes.put(key,node(key,msg.has("parent_id")?str(msg,"parent_id"):previous,msg));previous=key;
            }
            issues.add("来源仅含扁平消息，分支覆盖未确认");
        }
        if(nodes.length()==0||nodes.length()>50000)throw new JSONException("无有效消息或数量超限");
        Set<String> done=new HashSet<>(),parents=new HashSet<>();
        for(Iterator<String> it=nodes.keys();it.hasNext();){
            String at=it.next();if(done.contains(at))continue;
            Set<String> path=new HashSet<>();
            while(!at.isEmpty()&&!done.contains(at)){
                path.add(at);
                JSONObject n=nodes.getJSONObject(at);
                String parent=n.optString("parent");
                if(!parent.isEmpty()&&(!nodes.has(parent)||path.contains(parent))){
                    n.put("parent","");issues.add("分支不完整，仅显示可读部分");break;
                }
                parents.add(parent);at=parent;
            }
            done.addAll(path);
        }
        List<String> leaves=new ArrayList<>();
        for(Iterator<String> it=nodes.keys();it.hasNext();){String k=it.next();if(!parents.contains(k))leaves.add(k);}
        leaves.sort(Comparator.comparingLong(k->nodes.optJSONObject(k).optLong("time")));
        String current=str(in,"current_node");
        if(!nodes.has(current)){issues.add("来源未标明有效的当前分支");current=leaves.get(leaves.size()-1);}
        if(!leaves.contains(current))leaves.add(current);
        return new JSONObject().put("id",id).put("remote",remote).put("space",workspace)
                .put("title",title.isEmpty()?"未命名会话":title).put("updated",time(in,"update_time","updated_at"))
                .put("observed",System.currentTimeMillis()).put("nodes",nodes).put("leaves",new JSONArray(leaves))
                .put("current",current).put("issues",new JSONArray(issues)).put("tags",new JSONArray());
    }
    static List<JSONObject> branch(JSONObject c,String leaf){
        JSONObject nodes=c.optJSONObject("nodes");List<JSONObject> chain=new ArrayList<>();
        for(JSONObject n=nodes.optJSONObject(leaf);n!=null;n=nodes.optJSONObject(n.optString("parent"))){
            if(!n.optString("text").isEmpty()||n.optJSONArray("files").length()>0)chain.add(n);
        }
        Collections.reverse(chain);return chain;
    }
    static String locate(JSONObject c,String hit){
        if(hit.isEmpty())return c.optString("current");
        Set<String> seen=new HashSet<>();JSONArray ends=c.optJSONArray("leaves");
        JSONObject nodes=c.optJSONObject("nodes");
        for(int i=0;i<ends.length();i++){
            String at=ends.optString(i);
            while(!at.isEmpty()&&seen.add(at)){
                if(hit.equals(at))return ends.optString(i);
                at=nodes.optJSONObject(at).optString("parent");
            }
        }
        return c.optString("current");
    }
    static boolean covers(JSONObject before,JSONObject after)throws JSONException{
        if(before.optLong("updated")>after.optLong("updated"))return false;
        JSONObject old=before.getJSONObject("nodes"),next=after.getJSONObject("nodes");
        for(Iterator<String> it=old.keys();it.hasNext();){
            String key=it.next();JSONObject a=old.getJSONObject(key),b=next.optJSONObject(key);
            if(b==null||!str(a,"parent").equals(str(b,"parent"))||!str(a,"role").equals(str(b,"role"))||
                    !a.optString("text").equals(b.optString("text")))return false;
            JSONArray left=a.getJSONArray("files"),right=b.getJSONArray("files");
            Set<String> ids=new HashSet<>();
            for(int j=0;j<right.length();j++)ids.add(right.getJSONObject(j).optString("ref"));
            for(int j=0;j<left.length();j++)if(!ids.contains(left.getJSONObject(j).optString("ref")))return false;
        }
        return true;
    }
}
