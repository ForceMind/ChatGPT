package com.forcemind.chatgpt.profiles;

import android.app.Activity;
import android.content.*;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import java.util.*;
import org.json.*;

/** Current screen owns the picker and its temporary permission. Only a
 * confirmed selection with the same digest can resume a stored checkpoint. */
final class ConversationImport {
    static final int PICK=715;
    private final ConversationLibraryActivity ui;
    private final Button recent;
    private volatile ConversationArchive input;
    private volatile boolean pause,cancel;
    private boolean checking,running,ready,picking;
    private JSONObject task;
    private TextView numbers;
    private ProgressBar bar;
    private StudioSheet sheet;

    ConversationImport(ConversationLibraryActivity activity,Button button){
        ui=activity;recent=button;
        recent.setOnClickListener(v->open(true));
        recent.setVisibility(View.GONE);
    }
    void restore(JSONObject saved){task=saved;updateButton();}
    private void updateButton(){
        recent.setVisibility(task==null&&!checking?View.GONE:View.VISIBLE);
        recent.setText(checking?"正在检查文件…":ready?"核对导入范围":running?"正在导入":pending()?"继续上次导入":"最近导入");
    }
    private boolean pending(){
        return task!=null && !"done".equals(task.optString("stage"))&&!"cancelled".equals(task.optString("stage"));
    }
    private StudioSheet page(String title){
        if(sheet!=null)sheet.dismiss();
        sheet=ui.sheet(title);return sheet;
    }
    void open(boolean report){
        if(checking||picking||!ui.active())return;
        if(ready){confirm();return;}
        if(running){progress();return;}
        if(task!=null&&(report||pending())){report();return;}
        guide(false);
    }
    private void guide(boolean local){
        StudioSheet s=page("导入会话记录");
        LinearLayout tabs=ui.row();
        tabs.addView(ui.button("如何导出",!local,()->guide(false)),ui.flex());
        tabs.addView(ui.button("已有导出包",local,()->guide(true)),ui.flex());
        s.body.addView(tabs);
        if(local){
            s.body.addView(ui.label("选择官方导出包",17,true));
            s.body.addView(ui.label("无需解压 ZIP，也可一起选择同批次的 JSON 分片。确认账号后才写入会话库。",15,false));
            s.body.addView(ui.meta("一次最多 32 个文件，合计 1 GiB。单份 JSON 64 MiB，合计 192 MiB。单条会话和单个附件各限 8 MiB。"));
        }else{
            s.body.addView(ui.label("1   在 ChatGPT 申请导出",16,true));
            s.body.addView(ui.meta("核对网页账号后，点击头像 → 设置 → 数据控制 → 导出数据，手动确认。"));
            s.body.addView(ui.label("2   下载 ZIP",16,true));
            s.body.addView(ui.meta("最长可能需要 7 天。收到通知后请在 24 小时内下载。过期可重新申请。"));
            s.body.addView(ui.label("3   回到会话库",16,true));
            s.body.addView(ui.meta("点「已有导出包」选择文件，核对账号和工作区。"));
            s.row("查看官方说明","","",()->{
                try{ui.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://help.openai.com/en/articles/7260999-exporting-your-chatgpt-history-and-data")));}
                catch(ActivityNotFoundException e){ui.notice("没有可用的浏览器");}
            });
        }
        s.action("选择本地文件",local,this::pick);
        if(!local)s.action("前往 ChatGPT",true,()->ui.web(""));
        s.show();
    }
    private void pick(){
        if(checking||running||picking||!ui.active())return;
        try{
            Intent picker=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                    .setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
            picking=true;ui.startActivityForResult(picker,PICK);
        }catch(ActivityNotFoundException e){picking=false;ui.notice("设备没有可用的文件选择器");}
    }
    void picked(int result,Intent data){
        if(!picking)return;
        picking=false;
        if(result!=Activity.RESULT_OK||data==null||!ui.active())return;
        List<Uri> uris=new ArrayList<>();
        if(data.getClipData()!=null){
            ClipData clip=data.getClipData();
            if(clip.getItemCount()>32){ui.notice("一次最多选择 32 个文件");return;}
            for(int i=0;i<clip.getItemCount();i++)uris.add(clip.getItemAt(i).getUri());
        }else uris.add(data.getData());
        if(sheet!=null)sheet.dismiss();
        checking=true;updateButton();
        ui.work(()->{
            ConversationArchive selected=null;
            try{
                selected=ConversationArchive.inspect(ui,uris);
                JSONObject job=ui.vault.prepare(selected);
                if(ui.dead)return;
                close();input=selected;selected=null;
                ui.post(()->{checking=false;task=job;ready=true;updateButton();confirm();});
            }catch(Exception failure){
                String text=failure instanceof ConversationArchive.Invalid?failure.getMessage():"无法读取文件，请检查权限、压缩包或 JSON 格式。";
                ui.post(()->{
                    checking=false;updateButton();StudioSheet s=page("文件检查失败");
                    s.body.addView(ui.error(text));s.action("重新选择",true,this::pick);s.show();
                });
            }finally{if(selected!=null)selected.close();}
        });
    }
    private void confirm(){
        if(input==null)return;
        StudioSheet s=page("核对导入范围");
        s.body.addView(ui.label(input.name,17,true));
        s.body.addView(ui.meta(input.parts+" 个分片  ·  "+input.rows.size()+" 条会话"));
        s.body.addView(ui.label("工作区    "+String.join("、",input.spaces),15,true));
        s.body.addView(ui.meta("确认文件属于当前账号。切换账号后需要重新选择。"));
        if(task.optInt("cursor")>0)s.body.addView(ui.label("将从第 "+(task.optInt("cursor")+1)+" 条继续。",15,false));
        s.action("重新选择",false,this::pick);
        s.action("确认导入",true,this::start);s.show();
    }
    private void progress(){
        StudioSheet s=page("正在导入");
        numbers=ui.label("",16,true);s.body.addView(numbers);
        bar=new ProgressBar(ui,null,android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(StudioTypography.INK));
        s.body.addView(bar);showCounts();
        s.body.addView(ui.meta("收起窗口后可从「正在导入」返回。取消后保留已写入的记录。"));
        s.action("取消导入",false,()->cancel=true);
        s.action("暂停",true,()->pause=true);s.show();
    }
    private void showCounts(){
        int i=task.optInt("cursor"),n=task.optInt("total");
        numbers.setText("已处理 "+i+" / "+n+" 条");bar.setMax(n);bar.setProgress(i);
    }
    private void start(){
        if(input==null||running||checking||!ui.active())return;
        pause=false;cancel=false;running=true;ready=false;updateButton();progress();
        final JSONObject initial=task;
        ui.work(()->{
            JSONObject current=initial;
            try{
                long nextUpdate=0;
                while(!ui.dead && !pause && !cancel && current.getInt("cursor")<current.getInt("total")){
                    current=ui.vault.next(input,current);
                    long now=android.os.SystemClock.uptimeMillis();
                    if(now>=nextUpdate){
                        JSONObject snapshot=current;
                        ui.post(()->{task=snapshot;showCounts();});nextUpdate=now+150;
                    }
                }
                if(ui.dead)return;
                boolean done=current.getInt("cursor")==current.getInt("total");
                if(!done)ui.vault.stop(current,cancel);
                if(done||cancel)close();
                finish(current,false);
            }catch(Exception failure){
                close();finish(current,true);
            }
        });
    }
    private void finish(JSONObject result,boolean failed){
        ui.post(()->{
            running=false;task=result;
            if(failed)try{task.put("stage","failed");}catch(JSONException ignored){}
            updateButton();ui.refresh();
            if(sheet!=null&&sheet.isShowing())report();
            else ui.notice(failed?"导入中断，请重新选择原文件。":"请在列表底部查看导入进度。");
        });
    }
    private void report(){
        String state=task.optString("stage");
        StudioSheet s=page("cancelled".equals(state)?"已取消":"failed".equals(state)?"导入未完成":pending()?"已暂停":"导入报告");
        s.body.addView(ui.label(task.optString("name"),16,true));
        s.body.addView(ui.meta("已处理 "+task.optInt("cursor")+" / "+task.optInt("total")+" 条"));
        s.body.addView(ui.label("已导入 "+task.optInt("added")+"   ·   已跳过 "+task.optInt("skipped")+"   ·   失败 "+task.optInt("failed"),15,false));
        s.body.addView(ui.meta("不可用的附件  "+task.optInt("missing")));
        JSONArray errors=task.optJSONArray("errors");
        if(errors!=null&&errors.length()>0){
            TextView list=ui.error(String.join("\n",messages(errors)));list.setVisibility(View.GONE);
            s.row("查看问题明细","","chevron",()->list.setVisibility(list.getVisibility()==View.GONE?View.VISIBLE:View.GONE));
            s.body.addView(list);
        }
        if(pending()&&input!=null){
            s.action("取消导入",false,()->{ui.work(()->{ui.vault.stop(task,true);close();ui.post(()->{s.dismiss();updateButton();});});});
            s.action("继续导入",true,this::start);
        }else{
            if(pending())s.body.addView(ui.error("请检查文件权限和剩余空间。重新选择同一批原文件后继续。"));
            s.action("重新选择",false,this::pick);s.action("进入会话库",true,s::dismiss);
        }
        s.show();
    }
    private List<String> messages(JSONArray errors){
        List<String> out=new ArrayList<>();for(int i=0;i<errors.length();i++)out.add(errors.optString(i));return out;
    }
    void close(){
        ConversationArchive old=input;input=null;
        if(old!=null)try{old.close();}catch(Exception ignored){}
    }
}
