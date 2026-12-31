package com.forcemind.chatgpt.profiles;

import java.util.*;
import java.util.function.BooleanSupplier;
import org.json.*;

final class ConversationSearch {
    static final int PAGE=50;
    static final class Hit {
        final JSONObject summary;
        final String message,snippet;
        Hit(JSONObject row,String id,String text,int start){
            summary=row;message=id;
            snippet=text.substring(Math.max(0,start-22),Math.min(text.length(),start+80)).replace('\n',' ');
        }
    }
    final List<Hit> hits=new ArrayList<>();
    final String word,space,role,tag,date;
    final boolean files;
    final int offset;
    int total;
    ConversationSearch(String text,String workspace,String author,String label,String day,boolean attachments,int from){
        word=text.trim().toLowerCase(Locale.ROOT);space=workspace;role=author;tag=label;date=day;files=attachments;offset=from;
    }
    private void add(JSONObject row,String id,String text,int start){
        if(total++>=offset && hits.size()<PAGE)hits.add(new Hit(row,id,text,start));
    }
    static List<String> labels(JSONObject row){
        List<String> out=new ArrayList<>();JSONArray tags=row.optJSONArray("tags");
        if(tags!=null)for(int i=0;i<tags.length();i++)out.add(tags.optString(i));
        return out;
    }
    void run(ConversationVault vault,List<JSONObject> entries,BooleanSupplier stale)throws Exception{
        vault.checkOwner();
        java.text.DateFormat format=new java.text.SimpleDateFormat("yyyy-MM-dd",Locale.ROOT);
        for(JSONObject row:entries){
            if(stale.getAsBoolean())return;
            if(!space.equals(row.optString("space"))||files&&row.optInt("files")==0 ||
                    !date.isEmpty()&&!date.equals(format.format(new Date(ConversationVault.date(row)))) ||
                    !tag.isEmpty()&&!labels(row).contains(tag))continue;
            if(word.isEmpty()&&role.isEmpty()){add(row,"",row.optString("snippet"),0);continue;}
            int before=total;
            JSONObject nodes=vault.read(row.getString("id")).getJSONObject("nodes");
            for(Iterator<String> it=nodes.keys();it.hasNext();){
                JSONObject n=nodes.getJSONObject(it.next());
                if(!role.isEmpty()&&!role.equals(n.optString("role")))continue;
                StringBuilder text=new StringBuilder(n.optString("text"));
                JSONArray list=n.getJSONArray("files");
                for(int j=0;j<list.length();j++)text.append(' ').append(list.getJSONObject(j).optString("name"));
                int at=text.toString().toLowerCase(Locale.ROOT).indexOf(word);
                if(at>=0)add(row,n.getString("id"),text.toString(),Math.min(at,text.length()));
            }
            if(total==before&&role.isEmpty()&&(row.optString("title")+" "+String.join(" ",labels(row))).toLowerCase(Locale.ROOT).contains(word))
                add(row,"",row.optString("snippet"),0);
        }
    }
}
