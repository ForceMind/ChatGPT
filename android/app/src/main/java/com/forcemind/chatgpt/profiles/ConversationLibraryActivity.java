package com.forcemind.chatgpt.profiles;

import android.app.Activity;
import android.app.DatePickerDialog;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.*;
import android.text.style.BackgroundColorSpan;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import androidx.activity.ComponentActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Standalone, non-exported native screen. No access to WebView or Gecko cookies. */
public final class ConversationLibraryActivity extends ComponentActivity {
    static final int OPEN=714;
    private static final String OWNER="libraryOwner",STORE="libraryStore",REMOTE="libraryConversation";
    private static final int INK=StudioTypography.INK,GRAY=0xfff4f4f5;
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private final android.os.Handler handler=new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable filter=()->query(0);
    private WorkspaceState.Account owner;
    private String space="",tag="",role="",day="";
    private boolean attachments,timeline,wide;
    private int offset;
    private volatile int epoch;
    private int readId;
    private EditText search;
    private LinearLayout pages,sidebar,reading,tools;
    private TextView scope,status;
    private Button recent,all,dates,tags;
    private ListView list;
    private ConversationImport importer;
    private ConversationReader reader;
    private List<JSONObject> entries=Collections.emptyList();
    private final List<StudioSheet> sheets=new ArrayList<>();
    volatile boolean dead;
    ConversationVault vault;

    static void launch(Activity activity,WorkspaceState.Account account){
        activity.startActivityForResult(new Intent(activity,ConversationLibraryActivity.class)
                .putExtra(OWNER,account.id).putExtra(STORE,account.storageId),OPEN);
    }
    static void openTab(WorkspaceState state,String current,Intent result){
        String id=result.getStringExtra(REMOTE);
        if(!current.equals(result.getStringExtra(OWNER))||!current.equals(state.activeAccount)||
                !state.current().storageId.equals(result.getStringExtra(STORE))||id==null||
                !id.isEmpty()&&!id.matches("[a-zA-Z0-9_-]{1,128}"))throw new IllegalStateException("请核对当前账号。");
        WorkspaceState.Tab tab=state.addTab(state.current());
        if(!id.isEmpty())tab.url="https://chatgpt.com/c/"+id;
    }
    void web(String remote){
        if(!active())return;
        setResult(RESULT_OK,new Intent().putExtra(OWNER,owner.id).putExtra(STORE,owner.storageId).putExtra(REMOTE,remote));
        finish();
    }
    boolean active(){
        if(dead||isFinishing())return false;
        try{
            WorkspaceState.Account current=WorkspaceFiles.read(getFilesDir()).current();
            if(owner!=null&&current.id.equals(owner.id)&&current.storageId.equals(owner.storageId))return true;
        }catch(Exception ignored){}
        notice("账号已切换，请重新打开会话库。");finish();return false;
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        try{
            owner=WorkspaceFiles.read(getFilesDir()).current();
            if(!owner.id.equals(getIntent().getStringExtra(OWNER))||!owner.storageId.equals(getIntent().getStringExtra(STORE))){finish();return;}
        }catch(Exception e){finish();return;}
        wide=getResources().getConfiguration().screenWidthDp>=760&&getResources().getConfiguration().fontScale<1.6f;
        LinearLayout root=column();root.setBackgroundColor(Color.WHITE);setContentView(root);
        ViewCompat.setOnApplyWindowInsetsListener(root,(v,insets)->{
            androidx.core.graphics.Insets bars=insets.getInsets(WindowInsetsCompat.Type.systemBars()|WindowInsetsCompat.Type.ime());
            v.setPadding(bars.left,bars.top,bars.right,bars.bottom);return insets;
        });
        pages=row();sidebar=column();reading=column();sidebar.setBackgroundColor(wide?0xfffafafa:Color.WHITE);
        sidebar.setPadding(dp(16),0,dp(16),0);reading.setPadding(dp(16),0,dp(16),0);
        LinearLayout top=row();
        top.addView(icon("back","返回网页",this::finish));
        top.addView(title("会话库",22),flex());
        scope=meta("");scope.setOnClickListener(v->filters());
        recent=button("最近导入",false,()->{});importer=new ConversationImport(this,recent);
        Button select=button("导入记录",true,()->importer.open(false));
        if(wide){top.addView(scope,flex());top.setPadding(dp(10),dp(6),dp(18),dp(6));root.addView(top);}
        else {sidebar.addView(top);sidebar.addView(scope);}
        top.addView(select);top.setMinimumHeight(dp(62));account(scope);
        search=new EditText(this);search.setSingleLine(true);search.setSaveEnabled(false);search.setHint("搜索标题和消息");
        search.setHintTextColor(StudioTypography.MUTED);search.setTextColor(INK);search.setTextSize(15);
        search.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
        search.setBackground(shape(0xfff5f5f6,12));search.setPadding(dp(12),dp(8),dp(12),dp(8));search.setMinimumHeight(dp(46));
        search.setCompoundDrawablesWithIntrinsicBounds(new StudioIcon("search"),null,null,null);search.setCompoundDrawablePadding(dp(9));
        search.addTextChangedListener(new TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(Editable s){epoch++;handler.removeCallbacks(filter);handler.postDelayed(filter,180);}
        });
        sidebar.addView(search);
        LinearLayout nav=row();
        all=button("全部会话",false,this::clear);
        dates=button("时间线",false,()->{timeline=true;tag="";query(0);});
        tags=button("标签",false,this::labels);
        for(Button tab:new Button[]{all,dates,tags}){
            tab.setPadding(dp(2),dp(4),dp(2),dp(4));nav.addView(tab,flex());
        }
        nav.addView(icon("filter","筛选",this::filters));sidebar.addView(nav);
        status=meta("读取中…");status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);sidebar.addView(status);
        list=new ListView(this);list.setDivider(null);list.setSelector(android.R.drawable.list_selector_background);
        sidebar.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        tools=row();sidebar.addView(tools);sidebar.addView(recent,new LinearLayout.LayoutParams(-1,-2));
        pages.addView(sidebar,new LinearLayout.LayoutParams(wide?dp(325):-1,-1));
        pages.addView(reading,new LinearLayout.LayoutParams(0,-1,1));root.addView(pages,new LinearLayout.LayoutParams(-1,0,1));
        reading.setVisibility(wide?View.VISIBLE:View.GONE);
        reader=new ConversationReader(this,reading);
        if(wide)reading.addView(meta("选择一条会话"));
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true){
            @Override public void handleOnBackPressed(){if(reader.current!=null)back(false);else finish();}
        });
        initialize();
    }
    private void initialize(){
        work(()->{
            if(vault==null)vault=new ConversationVault(this,owner.id);
            JSONObject saved=vault.latest();
            post(()->{importer.restore(saved);refresh();});
        });
    }
    @Override protected void onResume(){super.onResume();active();}
    @Override protected void onActivityResult(int code,int result,Intent data){
        super.onActivityResult(code,result,data);
        if(code==ConversationImport.PICK&&importer!=null)importer.picked(result,data);
    }
    @Override protected void onDestroy(){
        dead=true;epoch++;handler.removeCallbacksAndMessages(null);
        for(StudioSheet s:new ArrayList<>(sheets))s.dismiss();
        executor.execute(()->{if(importer!=null)importer.close();if(vault!=null)vault.close();});
        executor.shutdown();super.onDestroy();
    }
    interface Task {void run()throws Exception;}
    void work(Task task){
        if(dead)return;
        executor.execute(()->{
            if(dead)return;
            try{task.run();}catch(Exception e){
                post(()->{status.setText("会话库读取失败");tools.removeAllViews();
                    tools.addView(button("重试",false,this::initialize));
                    notice("请检查设备密钥和可用空间，已保留本地记录。");});
            }
        });
    }
    void post(Runnable action){if(!dead)handler.post(()->{if(active())action.run();});}
    void notice(String msg){Toast.makeText(this,msg,Toast.LENGTH_SHORT).show();}
    StudioSheet sheet(String title){
        StudioSheet s=new StudioSheet(this,title,owner.name+"  ·  "+(space.isEmpty()?"本地会话库":space));
        sheets.add(s);s.setOnDismissListener(d->sheets.remove(s));return s;
    }
    void refresh(){
        work(()->{
            List<JSONObject> next=vault.catalog();
            post(()->{entries=next;if(space.isEmpty()&&!entries.isEmpty())space=entries.get(0).optString("space");query(0);});
        });
    }
    private void clear(){
        day="";tag="";role="";attachments=false;timeline=false;
        search.setText("");handler.removeCallbacks(filter);query(0);
    }
    private Set<String> spaces(){
        Set<String> values=new TreeSet<>();for(JSONObject row:entries)values.add(row.optString("space"));return values;
    }
    private void filters(){
        StudioSheet s=sheet("筛选");
        s.body.addView(label("工作区",16,true));
        for(String value:spaces())s.row(value,"",space.equals(value)?"check":"",()->{
            if(!value.equals(space)){space=value;back(false);clear();}s.dismiss();
        });
        s.row("日期",day.isEmpty()?"全部日期":day,"history",()->{
            s.dismiss();Calendar c=Calendar.getInstance();
            new DatePickerDialog(this,(v,y,m,d)->{day=String.format(Locale.ROOT,"%04d-%02d-%02d",y,m+1,d);query(0);},
                c.get(Calendar.YEAR),c.get(Calendar.MONTH),c.get(Calendar.DAY_OF_MONTH)).show();
        });
        for(String r:new String[]{"","user","assistant"})s.row(r.isEmpty()?"全部角色":r.equals("user")?"你":"ChatGPT","",role.equals(r)?"check":"",()->{role=r;s.dismiss();query(0);});
        s.row("有附件记录","",attachments?"check":"",()->{attachments=!attachments;s.dismiss();query(0);});
        s.action("清除条件",false,()->{s.dismiss();clear();});s.show();
    }
    private void labels(){
        StudioSheet s=sheet("本地标签");Set<String> labels=new TreeSet<>();
        for(JSONObject item:entries)if(space.equals(item.optString("space")))labels.addAll(ConversationSearch.labels(item));
        if(labels.isEmpty())s.body.addView(meta("暂无标签，可在会话详情中添加。"));
        for(String label:labels)s.row(label,"",label.equals(tag)?"check":"",()->{tag=label;timeline=false;s.dismiss();query(0);});
        s.show();
    }
    private void query(int from){
        if(vault==null||dead)return;
        offset=from;final int sequence=++epoch;
        account(scope);status.setText("正在搜索…");
        final List<JSONObject> data=entries;
        ConversationSearch q=new ConversationSearch(search.getText().toString(),space,role,tag,day,attachments,offset);
        work(()->{
            q.run(vault,data,()->dead||sequence!=epoch);
            if(!dead&&sequence==epoch)post(()->{if(sequence==epoch)display(q);});
        });
    }
    private void display(ConversationSearch q){
        boolean filtered=!q.word.isEmpty()||!role.isEmpty()||!day.isEmpty()||attachments||!tag.isEmpty();
        status.setText(q.total==0?(filtered?"没有匹配的消息":"还没有本地会话"):(tag.isEmpty()?"当前账号":tag)+"  ·  "+q.total+(filtered?" 条结果":" 条会话"));
        for(Button b:new Button[]{all,tags,dates}){
            boolean selected=b==(timeline?dates:tag.isEmpty()?all:tags);
            b.setTypeface(null,selected?Typeface.BOLD:Typeface.NORMAL);b.setTextColor(selected?INK:StudioTypography.MUTED);
            b.setBackgroundColor(Color.TRANSPARENT);b.getPaint().setUnderlineText(selected);
        }
        tools.removeAllViews();
        if(q.total==0)tools.addView(button(filtered?"返回全部会话":"导入记录",false,()->{if(filtered)clear();else importer.open(false);}),flex());
        if(offset>0)tools.addView(button("上一页",false,()->query(Math.max(0,offset-ConversationSearch.PAGE))),flex());
        if(offset+ConversationSearch.PAGE<q.total)tools.addView(button("下一页",false,()->query(offset+ConversationSearch.PAGE)),flex());
        list.setAdapter(new BaseAdapter(){
            public int getCount(){return q.hits.size();}
            public Object getItem(int i){return q.hits.get(i);}
            public long getItemId(int i){return i;}
            public View getView(int i,View recycled,ViewGroup parent){
                ConversationSearch.Hit hit=q.hits.get(i);JSONObject c=hit.summary;
                String date=date(ConversationVault.date(c),"MM 月 dd 日");
                LinearLayout result=column();
                if(i==0||!date.equals(date(ConversationVault.date(q.hits.get(i-1).summary),"MM 月 dd 日")))result.addView(meta(date));
                LinearLayout cell=column();cell.setPadding(dp(10),dp(9),dp(6),dp(10));
                if(reader.current!=null&&reader.current.optString("id").equals(c.optString("id")))cell.setBackground(shape(0xffebebed,10));
                LinearLayout row=row();TextView title=title(c.optString("title"),16);
                title.setText(mark(c.optString("title"),q.word));row.addView(title,flex());row.addView(meta(date(ConversationVault.date(c),"HH:mm")));
                cell.addView(row);TextView snippet=meta("");snippet.setText(mark(hit.snippet,q.word));snippet.setMaxLines(2);snippet.setEllipsize(TextUtils.TruncateAt.END);cell.addView(snippet);
                if(timeline)cell.addView(meta("导入本机  ·  "+date(c.optLong("observed"),"MM-dd HH:mm")));
                result.addView(cell);return result;
            }
        });
        list.setOnItemClickListener((parent,v,pos,id)->{
            ConversationSearch.Hit hit=q.hits.get(pos);
            if(!hit.summary.optString("space").equals(space))return;
            int serial=++readId;
            work(()->{
                vault.checkOwner();JSONObject c=vault.read(hit.summary.getString("id"));
                String leaf=ConversationRecord.locate(c,hit.message);
                post(()->{
                    if(serial!=readId)return;
                    getSystemService(InputMethodManager.class).hideSoftInputFromWindow(search.getWindowToken(),0);
                    search.clearFocus();sidebar.setVisibility(wide?View.VISIBLE:View.GONE);reading.setVisibility(View.VISIBLE);
                    reader.open(c,leaf,hit.message,q.word);list.invalidateViews();
                });
            });
        });
    }
    void back(boolean focus){
        readId++;
        if(!wide||!focus){
            reader.current=null;reading.removeAllViews();reading.setVisibility(wide?View.VISIBLE:View.GONE);
            if(wide)reading.addView(meta("选择一条会话"));sidebar.setVisibility(View.VISIBLE);list.invalidateViews();
        }
        if(focus){search.requestFocus();search.selectAll();search.post(()->getSystemService(InputMethodManager.class).showSoftInput(search,0));}
    }
    static String date(long time,String pattern){
        return time==0?"时间未知":new java.text.SimpleDateFormat(pattern,Locale.ROOT).format(new Date(time));
    }
    static CharSequence mark(String text,String query){
        if(query.isEmpty())return text;
        SpannableString out=new SpannableString(text);String lower=text.toLowerCase(Locale.ROOT);
        for(int i=lower.indexOf(query);i>=0&&i+query.length()<=text.length();i=lower.indexOf(query,i+query.length()))
            out.setSpan(new BackgroundColorSpan(0xffdddddf),i,i+query.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return out;
    }
    void account(TextView view){
        view.setText(owner.name+(space.isEmpty()?"":"  /  "+space));
        GradientDrawable dot=shape(Color.parseColor(owner.color),9);dot.setSize(dp(8),dp(8));
        view.setCompoundDrawablesWithIntrinsicBounds(dot,null,null,null);view.setCompoundDrawablePadding(dp(8));
    }
    int dp(int value){return StudioTypography.dp(this,value);}
    LinearLayout.LayoutParams flex(){return new LinearLayout.LayoutParams(0,-2,1);}
    LinearLayout row(){LinearLayout v=new LinearLayout(this);v.setGravity(Gravity.CENTER_VERTICAL);return v;}
    LinearLayout column(){LinearLayout v=new LinearLayout(this);v.setOrientation(LinearLayout.VERTICAL);return v;}
    GradientDrawable shape(int color,int radius){GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(radius));return d;}
    TextView label(String text,int size,boolean bold){
        TextView v=new TextView(this);v.setText(text);StudioTypography.text(v,size);v.setTextColor(INK);
        v.setPadding(0,dp(6),0,dp(6));if(bold)v.setTypeface(null,Typeface.BOLD);return v;
    }
    TextView title(String text,int size){
        TextView v=label(text,size,true);v.setMaxLines(2);v.setEllipsize(TextUtils.TruncateAt.END);return v;
    }
    TextView meta(String text){TextView v=label(text,13,false);StudioTypography.meta(v);return v;}
    TextView error(String text){TextView v=label(text,14,false);v.setTextColor(0xff923932);return v;}
    Button button(String text,boolean primary,Runnable action){
        Button b=new Button(this);StudioTypography.button(b);b.setText(text);b.setBackground(shape(primary?INK:GRAY,11));
        if(primary)b.setTextColor(Color.WHITE);b.setOnClickListener(v->action.run());return b;
    }
    ImageButton icon(String key,String text,Runnable action){
        ImageButton b=new ImageButton(this);b.setImageDrawable(new StudioIcon(key));b.setContentDescription(text);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);b.setBackgroundResource(android.R.drawable.list_selector_background);
        b.setMinimumWidth(dp(48));b.setMinimumHeight(dp(48));b.setPadding(dp(13),dp(13),dp(13),dp(13));b.setOnClickListener(v->action.run());return b;
    }
}
