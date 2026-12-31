package com.forcemind.chatgpt.profiles;

import android.content.*;
import android.graphics.*;
import android.text.InputFilter;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.json.*;

final class ConversationReader {
    private final ConversationLibraryActivity ui;
    private final LinearLayout panel;
    private String selected,word;
    private List<JSONObject> chain;
    private ListView messages;
    private int generation;
    JSONObject current;
    ConversationReader(ConversationLibraryActivity activity,LinearLayout view){ui=activity;panel=view;}
    void open(JSONObject record,String leaf,String hit,String term){
        current=record;selected=leaf;word=term;generation++;panel.removeAllViews();
        chain=ConversationRecord.branch(current,leaf);
        LinearLayout top=ui.row();
        boolean tablet=ui.getResources().getConfiguration().screenWidthDp>=760&&ui.getResources().getConfiguration().fontScale<1.6f;
        if(!tablet)top.addView(ui.icon("back","返回会话列表",()->ui.back(false)));
        top.addView(ui.title(record.optString("title"),19),ui.flex());
        String remote=current.optString("remote");
        Button original=ui.button("打开原会话",false,()->ui.web(remote));
        original.setEnabled(remote.matches("[a-zA-Z0-9_-]{1,128}"));
        if(tablet)top.addView(original);else top.addView(ui.icon("search","搜索会话",()->ui.back(true)));
        top.addView(ui.icon("info","会话详情",this::details));panel.addView(top);
        LinearLayout scope=ui.row();TextView account=ui.meta("");ui.account(account);scope.addView(account,ui.flex());
        List<String> labels=ConversationSearch.labels(record);
        if(!labels.isEmpty())scope.addView(ui.meta(labels.get(0)));
        panel.addView(scope);
        messages=new ListView(ui);messages.setDivider(null);
        String time=ConversationLibraryActivity.date(record.optLong("updated"),"MM 月 dd 日  HH:mm");
        TextView source=ui.meta("官方导出包  ·  "+time);source.setGravity(Gravity.CENTER);messages.addHeaderView(source,null,false);
        JSONArray issues=record.optJSONArray("issues");
        if(issues!=null)for(int i=0;i<issues.length();i++)messages.addHeaderView(ui.meta(issues.optString(i)),null,false);
        JSONArray leaves=record.optJSONArray("leaves");int index=0;
        for(int i=0;i<leaves.length();i++)if(leaf.equals(leaves.optString(i)))index=i;
        final int branch=index;
        if(leaves.length()>1){
            LinearLayout row=ui.row();row.addView(ui.meta("分支"));
            ImageButton prev=ui.icon("back","上一分支",()->open(record,leaves.optString(branch-1),"",term));
            ImageButton next=ui.icon("next","下一分支",()->open(record,leaves.optString(branch+1),"",term));
            prev.setEnabled(branch>0);next.setEnabled(branch+1<leaves.length());
            if(!prev.isEnabled())prev.setAlpha(.35f);
            if(!next.isEnabled())next.setAlpha(.35f);
            row.addView(prev);row.addView(ui.label((branch+1)+" / "+leaves.length(),14,true));row.addView(next);
            messages.addFooterView(row,null,false);
        }
        messages.setAdapter(new BaseAdapter(){
            public int getCount(){return chain.size();}
            public Object getItem(int i){return chain.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,ViewGroup parent){return message(chain.get(i));}
        });
        panel.addView(messages,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout footer=ui.row();
        footer.addView(ui.meta(tablet?"本地只读副本   ·   如需继续聊天，请打开原会话。":"本地只读副本"),ui.flex());
        if(!tablet)footer.addView(original);panel.addView(footer);
        for(int i=0;i<chain.size();i++)if(hit.equals(chain.get(i).optString("id"))){
            messages.setSelection(messages.getHeaderViewsCount()+i);break;
        }
    }
    private View message(JSONObject item){
        LinearLayout root=ui.column();boolean user="user".equals(item.optString("role"));
        root.setPadding(0,ui.dp(8),0,ui.dp(12));
        root.setGravity(user?Gravity.END:Gravity.START);
        String author=user?"你":"assistant".equals(item.optString("role"))?"ChatGPT":"其他消息";
        root.addView(ui.label(author,15,true),-2,-2);
        JSONArray files=item.optJSONArray("files");
        for(int i=0;i<files.length();i++){
            JSONObject f=files.optJSONObject(i);boolean usable=f.optBoolean("available");
            Button b=ui.button(f.optString("name")+(usable?"":"\n"+f.optString("reason")),false,()->preview(f));
            b.setEnabled(usable);root.addView(b,-2,-2);
        }
        String text=item.optString("text");
        if(!text.isEmpty()){
            TextView content=ui.label("",16,false);content.setText(ConversationLibraryActivity.mark(text,word));content.setLineSpacing(ui.dp(4),1);
            if(user){content.setBackground(ui.shape(0xfff4f4f5,16));content.setPadding(ui.dp(15),ui.dp(11),ui.dp(15),ui.dp(11));}
            root.addView(content,-2,-2);
            Button copy=ui.button("复制",false,()->{
                if(!ui.active())return;
                ui.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("会话消息",text));ui.notice("已复制消息");
            });copy.setBackgroundColor(Color.TRANSPARENT);copy.setTextColor(StudioTypography.MUTED);root.addView(copy,-2,-2);
        }
        return root;
    }
    private void details(){
        StudioSheet s=ui.sheet("会话详情");
        s.body.addView(ui.label("本地标签",16,true));
        for(String tag:ConversationSearch.labels(current))s.row(tag,"移除本地标签","close",()->changeTag(s,tag,false));
        s.row("添加标签","","plus",()->{
            StudioSheet form=ui.sheet("添加本地标签");EditText field=new EditText(ui);
            field.setHint("标签名称");field.setSingleLine(true);field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});form.body.addView(field);
            form.action("保存",true,()->{
                String value=field.getText().toString().trim();if(value.isEmpty()){field.setError("请输入标签名称");return;}
                form.dismiss();changeTag(s,value,true);
            });form.show();
        });
        Map<String,JSONObject> files=new LinkedHashMap<>();
        for(JSONObject n:chain){
            JSONArray list=n.optJSONArray("files");
            for(int i=0;i<list.length();i++){
                JSONObject f=list.optJSONObject(i);files.put(f.optString("ref")+"\n"+f.optString("name"),f);
            }
        }
        s.body.addView(ui.label("附件  "+files.size(),16,true));
        if(files.isEmpty())s.body.addView(ui.meta("此分支没有附件记录"));
        for(JSONObject file:files.values()){
            boolean available=file.optBoolean("available");
            LinearLayout row=s.row(file.optString("name"),available?"已保存到本地":file.optString("reason"),"file",()->preview(file));
            if(!available){row.setEnabled(false);row.setAlpha(.65f);}
        }
        s.body.addView(ui.label("时间线",16,true));
        if(!chain.isEmpty())s.row("开始会话",ConversationLibraryActivity.date(chain.get(0).optLong("time"),"MM-dd HH:mm"),"history",
                ()->{s.dismiss();messages.setSelection(0);});
        JSONArray leaves=current.optJSONArray("leaves");
        for(int i=0;i<leaves.length();i++){
            String leaf=leaves.optString(i);JSONObject node=current.optJSONObject("nodes").optJSONObject(leaf);
            s.row("第 "+(i+1)+" 个分支",ConversationLibraryActivity.date(node.optLong("time"),"MM-dd HH:mm"),
                    leaf.equals(selected)?"check":"chat",()->{s.dismiss();open(current,leaf,leaf,word);});
        }
        s.body.addView(ui.meta("导入本机   "+ConversationLibraryActivity.date(current.optLong("observed"),"yyyy-MM-dd HH:mm")));
        s.show();
    }
    private void changeTag(StudioSheet s,String label,boolean add){
        int token=generation;String id=current.optString("id");
        ui.work(()->{
            JSONObject changed=ui.vault.tag(id,label,add);
            ui.post(()->{
                if(current!=null&&token==generation){
                    int first=messages.getFirstVisiblePosition(),top=messages.getChildCount()==0?0:messages.getChildAt(0).getTop();
                    s.dismiss();open(changed,selected,"",word);messages.setSelectionFromTop(first,top);details();
                }
                ui.refresh();
            });
        });
    }
    private void preview(JSONObject file){
        if(!file.optBoolean("available"))return;
        StudioSheet s=ui.sheet(file.optString("name"));s.body.addView(ui.meta("正在读取…"));s.show();
        String id=current.optString("id");
        ui.work(()->{
            Bitmap image=null;String body=null;
            try{
                byte[] data=ui.vault.preview(id,file);
                String mime=file.optString("mime").toLowerCase(Locale.ROOT),name=file.optString("name").toLowerCase(Locale.ROOT);
                if(mime.matches("image/(png|jpeg|webp|gif)")||name.matches(".*\\.(png|jpg|jpeg|webp|gif)")){
                    BitmapFactory.Options opts=new BitmapFactory.Options();opts.inJustDecodeBounds=true;
                    BitmapFactory.decodeByteArray(data,0,data.length,opts);
                    if(opts.outWidth>0&&opts.outHeight>0&&opts.outWidth<=65536&&opts.outHeight<=65536){
                        opts.inSampleSize=1;while(Math.max(opts.outWidth,opts.outHeight)/opts.inSampleSize>1600)opts.inSampleSize*=2;
                        opts.inJustDecodeBounds=false;image=BitmapFactory.decodeByteArray(data,0,data.length,opts);
                    }
                }else if(mime.startsWith("text/")||mime.equals("application/json")||name.matches(".*\\.(md|json|txt|csv|log|xml|html?)")){
                    int limit=512*1024;
                    body=new String(data,0,Math.min(data.length,limit),StandardCharsets.UTF_8)+(data.length>limit?"\n仅显示前 512 KiB":"");
                }
            }catch(Exception ignored){body="文件读取失败，请重新核对来源。";}
            Bitmap bitmap=image;String text=body;
            ui.post(()->{
                if(!s.isShowing())return;
                s.body.removeAllViews();
                if(bitmap!=null){
                    ImageView v=new ImageView(ui);v.setAdjustViewBounds(true);v.setImageBitmap(bitmap);v.setContentDescription(file.optString("name"));s.body.addView(v);
                }else s.body.addView(ui.label(text==null?"暂不支持预览此格式，或文件已损坏。":text,15,false));
            });
        });
    }
}
