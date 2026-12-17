package com.forcemind.chatgpt.profiles;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.*;
import android.view.*;
import android.widget.*;
import androidx.activity.ComponentActivity;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;

/** Native account-owned controls; no JavaScript/native bridge is installed. */
public final class AssetWorkbenchActivity extends ComponentActivity {
    static final String ACCOUNT = "account";
    private final ExecutorService executor=Executors.newSingleThreadExecutor();
    private LinearLayout root,toolbar,batchActions;
    private View assetToolbar;
    private TextView title,downloadTab;
    private Button backEntry;
    private ImageButton downloadEntry;
    private AssetCenterDownloadIcon downloadIcon;
    private final Map<String, TextView> assetTabs = new LinkedHashMap<>();
    private String assetTab = "files", batchId = "", accountColor;
    private TransferTracker downloadStore;
    private AssetCenterDownloads downloadsView;
    private Runnable unsubscribeTransfers;
    private Set<String> completedDownloads = Collections.emptySet();
    private boolean refreshAfterDownload;
    private ListView list;
    private EditText search;
    private TextView subtitle,skillTab,agentTab;
    private AssetLedger ledger;
    private String accountId,accountName,mode="assets",filter="all",exportId;
    private volatile List<JSONObject> records=new ArrayList<>(),skills=new ArrayList<>(),agents=new ArrayList<>(),shown=new ArrayList<>();
    private String restoredQuery="";private int restoredPosition;private boolean restoreLibraryPosition;
    private boolean busy;
    private HandoffDialog handoffDialog;
    private volatile JSONObject pendingRender;
    private boolean renderLaunched;
    private int pendingTasks;
    private volatile boolean dead;
    private static final int INK=Color.rgb(23,23,23),GRAY=Color.rgb(245,245,245);

    @Override public void onCreate(Bundle state){
        super.onCreate(state);if(state!=null)exportId=state.getString("exportId");accountId=getIntent().getStringExtra(ACCOUNT);mode=getIntent().getBooleanExtra("skills",false)?"skills":"assets";
        if(state!=null&&accountId!=null&&accountId.equals(state.getString("libraryAccount"))&&!mode.equals("assets")){String savedMode=state.getString("libraryMode","skills");if(savedMode.equals("skills")||savedMode.equals("agents"))mode=savedMode;restoredQuery=state.getString("libraryQuery","");restoredPosition=state.getInt("libraryPosition",0);restoreLibraryPosition=true;}
        if ("assets".equals(mode)) {
            if (getIntent().getBooleanExtra("assetDownloads", false)) assetTab = "downloads";
            if (state != null && accountId != null && accountId.equals(state.getString("assetAccount"))) {
                assetTab = state.getString("assetTab", assetTab);
                batchId = state.getString("assetBatch", "");
                restoredQuery = state.getString("assetQuery", "");
                restoredPosition = state.getInt("assetPosition", 0);
                restoreLibraryPosition = true;
            }
        }
        if(state!=null&&state.containsKey("pendingRender"))try{
            pendingRender=new JSONObject(state.getString("pendingRender"));renderLaunched=state.getBoolean("renderLaunched");
            if(!renderLaunched){try{RenderTasks.cleanup(getCacheDir(),pendingRender.getString("task"));}catch(Exception ignored){}pendingRender=null;}
        }catch(JSONException ignored){}
        try{WorkspaceState.profile(accountId);WorkspaceState.Account owner=account();accountName=owner.name+(owner.email.isEmpty()?"":" · "+owner.email);accountColor=owner.color;}catch(Exception e){finish();return;}
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(Color.WHITE);root.setFocusableInTouchMode(true);root.requestFocus();
        root.setPadding(dp(16),0,dp(16),0);setContentView(root);
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root,(v,insets)->{
            androidx.core.graphics.Insets bars=insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars());
            int bottom=Math.max(bars.bottom,insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.ime()).bottom);
            v.setPadding(dp(16)+bars.left,bars.top,dp(16)+bars.right,bottom);return insets;
        });
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);header.setMinimumHeight(dp(58));root.addView(header,new LinearLayout.LayoutParams(-1,-2));
        backEntry=button("返回网页");header.addView(backEntry);backEntry.setOnClickListener(v->{if(!goBackFromBatch())finish();});
        title=text(mode.equals("assets")?"资产":"能力库",22);header.addView(title,new LinearLayout.LayoutParams(0,-2,1));title.setPadding(dp(12),0,0,0);
        title.setMaxLines(1);title.setEllipsize(TextUtils.TruncateAt.END);
        if ("assets".equals(mode)) {
            downloadEntry = new ImageButton(this);
            downloadIcon = new AssetCenterDownloadIcon(dp(26));
            downloadEntry.setImageDrawable(downloadIcon);
            downloadEntry.setScaleType(ImageView.ScaleType.CENTER);
            downloadEntry.setBackgroundResource(android.R.drawable.list_selector_background);
            downloadEntry.setContentDescription("下载管理");
            downloadEntry.setOnClickListener(view -> chooseAssetTab("downloads"));
            header.addView(downloadEntry, new LinearLayout.LayoutParams(dp(48), dp(48)));
        }
        subtitle=text(accountName+" · 独立账号空间",12);root.addView(subtitle);
        if ("assets".equals(mode)) {
            android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
            dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            dot.setColor(Color.parseColor(accountColor));
            dot.setBounds(0, 0, dp(8), dp(8));
            subtitle.setCompoundDrawables(dot, null, null, null);
            subtitle.setCompoundDrawablePadding(dp(7));
            LinearLayout navigation = new LinearLayout(this);
            String[] keys = {"files", "downloads", "groups", "unclassified"};
            String[] labels = {"文件", "下载", "批次", "未分类"};
            for (int i = 0; i < keys.length; i++) {
                final String key = keys[i];
                TextView tab = text(labels[i], 14);
                tab.setGravity(Gravity.CENTER);
                tab.setMinimumHeight(StudioTypography.controlHeight(this));
                tab.setFocusable(true);
                tab.setBackgroundResource(android.R.drawable.list_selector_background);
                tab.setOnClickListener(view -> chooseAssetTab(key));
                navigation.addView(tab, new LinearLayout.LayoutParams(0, -2, 1));
                assetTabs.put(key, tab);
            }
            downloadTab = assetTabs.get("downloads");
            root.addView(navigation, new LinearLayout.LayoutParams(-1, -2));
        }
        search=new EditText(this);search.setSingleLine(true);search.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2000)});search.setTextSize(15);search.setHint(mode.equals("assets")?"搜索文件名":"搜索能力、分类或任务");search.setHintTextColor(StudioTypography.MUTED);search.setPadding(dp(8),dp(8),dp(8),dp(8));search.setText(restoredQuery);root.addView(search,new LinearLayout.LayoutParams(-1,StudioTypography.lineBox(this,15,1,16,54)));
        toolbar=new LinearLayout(this);toolbar.setGravity(Gravity.CENTER_VERTICAL);toolbar.setMinimumHeight(StudioTypography.controlHeight(this));
        if(mode.equals("assets")){HorizontalScrollView toolsScroll=new HorizontalScrollView(this);toolsScroll.setHorizontalScrollBarEnabled(false);toolsScroll.setFillViewport(true);toolsScroll.addView(toolbar,new android.widget.FrameLayout.LayoutParams(-2,-2));root.addView(toolsScroll,new LinearLayout.LayoutParams(-1,-2));assetToolbar=toolsScroll;}else root.addView(toolbar,new LinearLayout.LayoutParams(-1,-2));
        if(mode.equals("assets")){
            Button add=button("导入文件");toolbar.addView(add);add.setOnClickListener(v->chooseImport());
            Button send=button("交给 GPT");toolbar.addView(send);send.setOnClickListener(v->openHandoff(Collections.emptyList(),""));
            Button filters=button("全部文件 ▾");toolbar.addView(filters);filters.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("查看文件")
                .setItems(new String[]{"全部文件","图片","网页 / HTML","文档 / 数据","收藏","回收站"},(d,i)->{filter=new String[]{"all","image","web","document","favorite","trash"}[i];filters.setText(new String[]{"全部文件 ▾","图片 ▾","网页 / HTML ▾","文档 / 数据 ▾","收藏 ▾","回收站 ▾"}[i]);render();}).show());
        }else{
            skillTab=capabilityTab("Skill …","skills");agentTab=capabilityTab("智能体 …","agents");toolbar.addView(skillTab,new LinearLayout.LayoutParams(0,-2,1));toolbar.addView(agentTab,new LinearLayout.LayoutParams(0,-2,1));
        }
        list=new ListView(this);list.setDividerHeight(0);root.addView(list,new LinearLayout.LayoutParams(-1,0,1));
        search.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int f){}public void onTextChanged(CharSequence s,int a,int b,int c){render();}public void afterTextChanged(Editable e){}});
        list.setOnItemClickListener((parent,view,position,id)->assetListClick(position));
        if ("assets".equals(mode)) {
            batchActions = new LinearLayout(this);
            batchActions.setOrientation(LinearLayout.VERTICAL);
            root.addView(batchActions);
            initAssetCenter();
            getOnBackPressedDispatcher().addCallback(this, new androidx.activity.OnBackPressedCallback(true) {
                @Override public void handleOnBackPressed() {
                    if (!goBackFromBatch()) finish();
                }
            });
            render();
        }
        load();
    }
    private void initAssetCenter() {
        downloadStore = TransferTracker.get(this);
        downloadsView = new AssetCenterDownloads(this, accountId, downloadStore,
            transfer -> previewAsset(transfer.assetId), transfer -> showBatch(transfer.batchId));
        root.addView(downloadsView, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    @Override protected void onStart() {
        super.onStart();
        if (downloadStore == null) return;
        updateTransfers();
        unsubscribeTransfers = downloadStore.subscribe(accountId, this::updateTransfers);
    }

    @Override protected void onStop() {
        if (unsubscribeTransfers != null) {
            unsubscribeTransfers.run();
            unsubscribeTransfers = null;
        }
        super.onStop();
    }

    private void updateTransfers() {
        if (dead || isFinishing() || isDestroyed()) return;
        List<TransferTask> snapshot = downloadStore.list(accountId);
        Set<String> completed = new HashSet<>();
        int active = 0;
        for (TransferTask task : snapshot) {
            if (AssetCenterDownloads.active(task)) active++;
            if ("ready".equals(task.status) && task.assetId != null && !task.assetId.isEmpty()) completed.add(task.assetId);
        }
        downloadIcon.setTransfers(snapshot);
        downloadTab.setText(active == 0 ? "下载" : "下载 " + active);
        downloadEntry.setContentDescription(active == 0 ? "下载管理" : "下载管理，" + active + " 项任务");
        downloadsView.update(snapshot, assetQuery());
        if (!completed.equals(completedDownloads)) {
            completedDownloads = completed;
            refreshAfterDownload = true;
            reloadDownloadedAssets();
        }
    }

    private void reloadDownloadedAssets() {
        if (!refreshAfterDownload || busy || ledger == null) return;
        refreshAfterDownload = false;
        enqueue(() -> { account(); records = ledger.list(); }, this::render);
    }

    private String assetQuery() {
        return search.getText().toString().trim().toLowerCase(Locale.ROOT);
    }

    private void chooseAssetTab(String tab) {
        if (tab.equals(assetTab) && batchId.isEmpty()) return;
        assetTab = tab;
        batchId = "";
        root.requestFocus();
        ((android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE))
            .hideSoftInputFromWindow(search.getWindowToken(), 0);
        if (search.length() != 0) search.setText("");
        else render();
    }

    private void updateAssetTabs() {
        for (Map.Entry<String, TextView> entry : assetTabs.entrySet()) {
            TextView tab = entry.getValue();
            boolean selected = entry.getKey().equals(assetTab);
            tab.setSelected(selected);
            tab.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
            tab.setTextColor(selected ? INK : StudioTypography.MUTED);
            int flag = android.graphics.Paint.UNDERLINE_TEXT_FLAG;
            tab.setPaintFlags(selected ? tab.getPaintFlags() | flag : tab.getPaintFlags() & ~flag);
        }
    }

    private Map<String, List<JSONObject>> batches() {
        Map<String, List<JSONObject>> result = new LinkedHashMap<>();
        for (JSONObject file : records) {
            String id = file.optString("batchId");
            if (!id.isEmpty() && !file.optBoolean("trashed") && "ready".equals(file.optString("status"))) {
                result.computeIfAbsent(id, ignored -> new ArrayList<>()).add(file);
            }
        }
        for (List<JSONObject> files : result.values()) {
            files.sort(Comparator.comparingLong(file -> file.optLong("createdAt")));
        }
        return result;
    }

    private boolean goBackFromBatch() {
        if (batchId.isEmpty()) return false;
        batchId = "";
        render();
        return true;
    }

    private void showBatch(String id) {
        if (id == null || id.isEmpty()) return;
        batchId = id;
        assetTab = "groups";
        if (search.length() > 0) search.setText("");
        else render();
    }

    private void previewAsset(String id) {
        if (id == null || id.isEmpty()) return;
        startActivity(new Intent(this, AssetPreviewActivity.class).putExtra(ACCOUNT, accountId).putExtra("asset", id));
    }

    private void showUnclassifiedActions(JSONObject file) {
        new AlertDialog.Builder(this).setTitle(file.optString("name"))
            .setItems(new String[]{"归入生成批次", "预览查看", "其他文件操作"}, (dialog, which) -> {
                if (which == 0) chooseBatch(file);
                else if (which == 1) previewAsset(file.optString("id"));
                else assetActions(file);
            }).show();
    }

    private void chooseBatch(JSONObject file) {
        List<String> ids = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        ids.add("");
        labels.add("新建批次");
        for (Map.Entry<String, List<JSONObject>> entry : batches().entrySet()) {
            ids.add(entry.getKey());
            List<JSONObject> files = entry.getValue();
            labels.add(files.get(0).optString("name") + " · " + files.size() + " 个文件");
        }
        new AlertDialog.Builder(this).setTitle("归入生成批次")
            .setItems(labels.toArray(new String[0]), (dialog, which) ->
                new AlertDialog.Builder(this).setTitle("移动到「" + labels.get(which) + "」？")
                    .setMessage(file.optString("name") + "\n此操作只移动当前账号资产库里的文件。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("确认归组", (confirm, button) -> {
                        String[] grouped = new String[1];
                        task(() -> {
                            account();
                            grouped[0] = ledger.group(file.optString("id"), ids.get(which));
                            records = ledger.list();
                        }, () -> showBatch(grouped[0]));
                    }).show()
            ).setNegativeButton("取消", null).show();
    }

    private void renderBatches(String query) {
        Map<String, List<JSONObject>> grouped = batches();
        List<JSONObject> files = grouped.get(batchId);
        batchActions.removeAllViews();
        if (files == null) {
            if (ledger != null) batchId = "";
            backEntry.setText("返回网页");
            List<JSONObject> entries = new ArrayList<>();
            for (Map.Entry<String, List<JSONObject>> group : grouped.entrySet()) {
                List<JSONObject> members = group.getValue();
                boolean matches = members.stream().anyMatch(file ->
                    file.optString("name").toLowerCase(Locale.ROOT).contains(query));
                if (matches) entries.add(members.get(0));
            }
            shown = entries;
            subtitle.setText(accountName + " · " + entries.size() + " 个批次");
            title.setText("资产");
            bindAssetRows("这里还没有匹配的批次\n可从「未分类」选择文件归组。", true, grouped);
            return;
        }
        backEntry.setText("返回批次");
        title.setText(files.get(0).optString("name"));
        long total = 0;
        final List<String> selected = new ArrayList<>();
        List<JSONObject> entries = new ArrayList<>();
        JSONObject origin = null;
        for (JSONObject file : files) {
            total += file.optLong("size");
            selected.add(file.optString("id"));
            if (file.optString("name").toLowerCase(Locale.ROOT).contains(query)) entries.add(file);
            if (origin == null && !file.optString("conversationId").isEmpty()) origin = file;
        }
        shown = entries;
        subtitle.setText(accountName + " · " + files.size() + " 个文件 · " + android.text.format.Formatter.formatShortFileSize(this, total));
        if (origin != null) {
            final JSONObject source = origin;
            Button viewOrigin = button("回到来源会话");
            viewOrigin.setOnClickListener(view -> AssetOrigin.open(this, accountId, source.optString("conversationId"), source.optString("answerId")));
            batchActions.addView(viewOrigin, new LinearLayout.LayoutParams(-1, -2));
        }
        Button send = button("整组交给 GPT");
        send.setBackgroundTintList(android.content.res.ColorStateList.valueOf(INK));
        send.setTextColor(Color.WHITE);
        send.setOnClickListener(view -> {
            if (selected.size() <= 20) openHandoff(selected, "");
            else chooseBatchAttachments(files);
        });
        batchActions.addView(send, new LinearLayout.LayoutParams(-1, -2));
        bindAssetRows("没有匹配的文件", false, grouped);
    }

    private void chooseBatchAttachments(List<JSONObject> files) {
        String[] names = new String[files.size()];
        for (int i = 0; i < names.length; i++) names[i] = files.get(i).optString("name");
        boolean[] checked = new boolean[names.length];
        LinkedHashSet<String> ids = new LinkedHashSet<>();
        new AlertDialog.Builder(this).setTitle("一次最多发送 20 个文件")
            .setMultiChoiceItems(names, checked, (dialog, which, selected) -> {
                String id = files.get(which).optString("id");
                if (!selected) ids.remove(id);
                else if (ids.size() < 20) ids.add(id);
                else {
                    ((AlertDialog) dialog).getListView().setItemChecked(which, false);
                    notice("已选满 20 个文件");
                }
            }).setNegativeButton("取消", null)
            .setPositiveButton("继续", (dialog, button) -> {
                if (ids.isEmpty()) notice("请至少选择一个文件");
                else openHandoff(new ArrayList<>(ids), "");
            }).show();
    }

    private void assetListClick(int position) {
        if (position < 0 || position >= shown.size()) return;
        JSONObject item = shown.get(position);
        if ("skills".equals(mode)) showSkill(item);
        else if ("agents".equals(mode)) showAgent(item);
        else if ("groups".equals(assetTab)) {
            if (batchId.isEmpty() || !batches().containsKey(batchId)) showBatch(item.optString("batchId"));
            else previewAsset(item.optString("id"));
        } else if ("unclassified".equals(assetTab)) showUnclassifiedActions(item);
        else assetActions(item);
    }

    private WorkspaceState.Account account() throws Exception {
        return WorkspaceFiles.read(getFilesDir()).find(accountId);
    }
    private boolean available(){if(dead)return false;try{account();return true;}catch(Exception e){return false;}}
    private void load(){
        task(()->{
            account();
            if(mode.equals("assets")){ledger=new AssetLedger(getFilesDir(),accountId);records=ledger.list();}
            else{SkillCatalog catalog=SkillCatalog.packaged(getAssets());skills=catalog.list();agents=catalog.agents();}
        },()->{render();if(ledger!=null&&ledger.recoveryNotice!=null)notice(ledger.recoveryNotice);});
    }
    private void render(){
        if(list==null || search==null)return;
        String query=assetQuery();
        if ("assets".equals(mode)) {
            updateAssetTabs();
            View old = root.findViewWithTag("empty-assets");
            if (old != null) root.removeView(old);
            list.setEmptyView(null);
            boolean transferTab = "downloads".equals(assetTab);
            boolean fileTab = "files".equals(assetTab);
            assetToolbar.setVisibility(fileTab ? View.VISIBLE : View.GONE);
            downloadsView.setVisibility(transferTab ? View.VISIBLE : View.GONE);
            list.setVisibility(transferTab ? View.GONE : View.VISIBLE);
            batchActions.setVisibility("groups".equals(assetTab) && !batchId.isEmpty() ? View.VISIBLE : View.GONE);
            title.setText("资产");
            backEntry.setText("返回网页");
            if (transferTab) {
                subtitle.setText(accountName);
                downloadsView.update(downloadStore.list(accountId), query);
                return;
            }
            if ("groups".equals(assetTab)) {
                renderBatches(query);
                return;
            }
        }
        shown=new ArrayList<>();
        for(JSONObject a:mode.equals("assets")?records:mode.equals("agents")?agents:skills){
            if(mode.equals("assets")){
                boolean trash=a.optBoolean("trashed");
                if ("unclassified".equals(assetTab)) {
                    if (trash || !a.optString("batchId").isEmpty() || !"ready".equals(a.optString("status"))) continue;
                } else if(trash!=filter.equals("trash"))continue;
                String mime=a.optString("mime"),name=a.optString("name").toLowerCase(Locale.ROOT);
                if("files".equals(assetTab) && filter.equals("image")&&!mime.startsWith("image/"))continue;
                if("files".equals(assetTab) && filter.equals("web")&&!mime.equals("text/html")&&!name.endsWith(".html"))continue;
                if("files".equals(assetTab) && filter.equals("document")&&(mime.startsWith("image/")||mime.equals("text/html")))continue;
                if("files".equals(assetTab) && filter.equals("favorite")&&!a.optBoolean("favorite"))continue;
            }
            String haystack=a.optString("name")+" "+a.optString("category")+" "+a.optString("description")+(mode.equals("assets")?"":" "+a.optString("instructions"));
            if(!haystack.toLowerCase(Locale.ROOT).contains(query))continue;shown.add(a);
        }
        subtitle.setText(accountName+" · "+(mode.equals("assets")?shown.size()+" 个文件":mode.equals("agents")?shown.size()+" 个智能体 · 互联网相关优先":shown.size()+" 个 Skill"));
        if(skillTab!=null){skillTab.setText("Skill "+skills.size());agentTab.setText("智能体 "+agents.size());for(TextView tab:new TextView[]{skillTab,agentTab}){boolean selected=mode.equals(tab.getTag());tab.setSelected(selected);tab.setTypeface(null,selected?android.graphics.Typeface.BOLD:android.graphics.Typeface.NORMAL);tab.setPaintFlags(selected?tab.getPaintFlags()|android.graphics.Paint.UNDERLINE_TEXT_FLAG:tab.getPaintFlags()&~android.graphics.Paint.UNDERLINE_TEXT_FLAG);tab.setTextColor(selected?INK:StudioTypography.MUTED);}}
        String emptyLabel;
        if (!"assets".equals(mode)) emptyLabel = "没有匹配的能力";
        else if (ledger == null) emptyLabel = "正在读取资产…";
        else if (ledger.recoveryNotice != null) emptyLabel = ledger.recoveryNotice;
        else if ("unclassified".equals(assetTab)) emptyLabel = "没有待归组的文件";
        else emptyLabel = "这里还没有匹配的文件\n从 ChatGPT 下载或导入本机文件后，会按账号保存在这里。";
        bindAssetRows(emptyLabel, false, Collections.emptyMap());
    }

    private void bindAssetRows(String emptyLabel, boolean batchRows, Map<String, List<JSONObject>> grouped) {
        list.setAdapter(new ArrayAdapter<JSONObject>(this,android.R.layout.simple_list_item_2,android.R.id.text1,shown){
            @Override public View getView(int position,View convert,ViewGroup parent){
                LinearLayout row;
                if(convert instanceof LinearLayout&&"studio-asset-row".equals(convert.getTag()))row=(LinearLayout)convert;
                else{row=new LinearLayout(AssetWorkbenchActivity.this);row.setTag("studio-asset-row");row.setOrientation(LinearLayout.VERTICAL);row.setPadding(dp(16),dp(12),dp(16),dp(12));row.setLayoutParams(new AbsListView.LayoutParams(-1,-2));TextView name=new TextView(AssetWorkbenchActivity.this);name.setId(android.R.id.text1);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);row.addView(name);TextView description=new TextView(AssetWorkbenchActivity.this);description.setId(android.R.id.text2);description.setMaxLines(mode.equals("assets")?2:3);description.setEllipsize(android.text.TextUtils.TruncateAt.END);row.addView(description);}
                JSONObject a=getItem(position);
                TextView first=row.findViewById(android.R.id.text1),second=row.findViewById(android.R.id.text2);first.setTextColor(INK);first.setTextSize(15);first.setTypeface(null,mode.equals("assets")?android.graphics.Typeface.NORMAL:android.graphics.Typeface.BOLD);first.setText(a.optString("name"));
                second.setTextColor(Color.DKGRAY);StudioTypography.text(second,14);
                if (batchRows) {
                    List<JSONObject> group = grouped.get(a.optString("batchId"));
                    second.setText(group.size() + " 个文件 · " + android.text.format.DateFormat.getDateFormat(AssetWorkbenchActivity.this).format(new Date(a.optLong("createdAt"))));
                } else second.setText(!mode.equals("assets")?a.optString("category")+(mode.equals("agents")&&a.optBoolean("internetPriority")?" · 互联网相关":"")+"\n"+a.optString("description"):
                    stateName(a.optString("status"))+" · "+android.text.format.Formatter.formatShortFileSize(AssetWorkbenchActivity.this,a.optLong("size"))+(a.optBoolean("favorite")?" · 已收藏":""));
                row.setMinimumHeight(dp(76));return row;
            }
        });
        if(restoreLibraryPosition && !shown.isEmpty()){list.setSelection(Math.max(0,restoredPosition));restoreLibraryPosition=false;}
        TextView empty=text(emptyLabel,14);
        empty.setGravity(Gravity.CENTER);empty.setPadding(dp(20),dp(40),dp(20),dp(40));
        View old=root.findViewWithTag("empty-assets");if(old!=null)root.removeView(old);
        empty.setTag("empty-assets");root.addView(empty);list.setEmptyView(empty);
    }
    private void chooseImport(){
        if(busy)return;
        Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        try{startActivityForResult(pick,10);}catch(RuntimeException e){notice("无法打开系统文件选择器");}
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request==12){renderResult(result,data);return;}
        if(result!=RESULT_OK||data==null)return;
        if(request==10){
            List<Uri> uris=new ArrayList<>();
            if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)uris.add(data.getClipData().getItemAt(i).getUri());
            else if(data.getData()!=null)uris.add(data.getData());
            if(uris.size()>100){notice("一次最多导入 100 个文件");return;}
            enqueue(()->{
                account();if(ledger==null)ledger=new AssetLedger(getFilesDir(),accountId);
                for(Uri uri:uris){
                    if(!"content".equals(uri.getScheme()))throw new IOException("请使用系统文档选择器");
                    String name="导入文件";try(Cursor c=getContentResolver().query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(c!=null&&c.moveToFirst())name=c.getString(0);}
                    try(InputStream input=getContentResolver().openInputStream(uri)){ledger.importCopy(input,name,getContentResolver().getType(uri),"import",null,this::available);}
                }
                records=ledger.list();
            },()->{render();notice("文件已复制到当前账号，原文件未修改");});
        }else if(request==11&&exportId!=null&&data.getData()!=null){
            String id=exportId;exportId=null;Uri destination=data.getData();
            enqueue(()->{
                account();if(ledger==null)ledger=new AssetLedger(getFilesDir(),accountId);if(!"content".equals(destination.getScheme()))throw new IOException("保存位置无效");
                File f=ledger.verifiedFile(id);
                try(InputStream in=java.nio.file.Files.newInputStream(f.toPath(),java.nio.file.LinkOption.NOFOLLOW_LINKS);OutputStream out=getContentResolver().openOutputStream(destination,"wt")){
                    if(out==null)throw new IOException("无法写入保存位置");byte[] buffer=new byte[32768];int n;while((n=in.read(buffer))!=-1)out.write(buffer,0,n);
                }catch(Exception e){try{android.provider.DocumentsContract.deleteDocument(getContentResolver(),destination);}catch(Exception ignored){}throw e;}
            },()->notice("文件已导出"));
        }
    }
    private void assetActions(JSONObject a){
        String id=a.optString("id");
        if(a.optBoolean("trashed")){
            new AlertDialog.Builder(this).setTitle(a.optString("name")).setItems(new String[]{"恢复文件","彻底删除"},(d,i)->{
                if(i==0)mutate(()->ledger.trash(id,false));else new AlertDialog.Builder(this).setTitle("彻底删除此文件？").setMessage("仅删除应用中的副本，此操作无法恢复。").setNegativeButton("取消",null).setPositiveButton("删除",(x,w)->mutate(()->ledger.remove(id))).show();
            }).show();return;
        }
        new AlertDialog.Builder(this).setTitle(a.optString("name")).setItems(new String[]{"预览查看","导出副本","转换格式",a.optBoolean("favorite")?"取消收藏":"收藏","重命名","移至回收站","交给 GPT"},(d,i)->{
            if(i==0)startActivity(new Intent(this,AssetPreviewActivity.class).putExtra(ACCOUNT,accountId).putExtra("asset",id));
            if(i==1){exportId=id;try{startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(a.optString("mime","application/octet-stream")).putExtra(Intent.EXTRA_TITLE,a.optString("name")),11);}catch(RuntimeException e){exportId=null;notice("无法打开保存位置选择器");}}
            if(i==2)convert(a);
            if(i==3)mutate(()->ledger.favorite(id,!a.optBoolean("favorite")));
            if(i==4){EditText name=new EditText(this);name.setText(a.optString("name"));new AlertDialog.Builder(this).setTitle("重命名应用中的副本").setView(name).setNegativeButton("取消",null).setPositiveButton("保存",(x,w)->mutate(()->ledger.rename(id,name.getText().toString()))).show();}
            if(i==5)mutate(()->ledger.trash(id,true));
            if(i==6)openHandoff(Collections.singletonList(id),"");
        }).show();
    }
    private void convert(JSONObject asset){
        if(busy)return;
        String kind=ConversionType.of(asset);
        if(kind.equals("pdf")){convertPdf(asset);return;}
        if(kind.equals("markdown")){new AlertDialog.Builder(this).setTitle("选择转换格式").setItems(new String[]{"HTML","PDF"},(d,i)->{if(i==0)convertDocument(asset);else convertRender(asset);}).show();return;}
        if(!RenderTasks.kind(asset).isEmpty()){convertRender(asset);return;}
        if(!DocumentConversions.formats(asset).isEmpty()){convertDocument(asset);return;}
        if(!kind.equals("image")){notice("此文件暂不支持本机转换，可导出后处理");return;}
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(24),dp(12),dp(24),0);
        fields.addView(text("新建副本，保留原件。动图仅转换第一帧；JPEG 的透明区域使用白底。",13));
        Spinner format=new Spinner(this),size=new Spinner(this);
        format.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"PNG","JPEG","WebP"}));
        size.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"原尺寸（最多 1600 万像素）","长边 640","长边 1280","长边 2048","长边 4096"}));size.setSelection(2);
        fields.addView(text("目标格式",12));fields.addView(format);fields.addView(text("目标尺寸，不放大原图",12));fields.addView(size);
        TextView value=text("JPEG / WebP 质量：90",12);fields.addView(value);SeekBar quality=new SeekBar(this);quality.setMax(99);quality.setProgress(89);fields.addView(quality);
        quality.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){public void onProgressChanged(SeekBar b,int p,boolean user){value.setText("JPEG / WebP 质量："+(p+1));}public void onStartTrackingTouch(SeekBar b){}public void onStopTrackingTouch(SeekBar b){}});
        new AlertDialog.Builder(this).setTitle("转换图片副本").setView(fields).setNegativeButton("取消",null).setPositiveButton("开始转换",(d,w)->{
            String output=new String[]{"png","jpeg","webp"}[format.getSelectedItemPosition()];int maximum=new int[]{0,640,1280,2048,4096}[size.getSelectedItemPosition()];int q=quality.getProgress()+1;
            task(()->{account();ImageConversions.convert(this,ledger,asset.optString("id"),output,maximum,q,this::available);records=ledger.list();},()->{render();notice("转换副本已归档，原文件未修改");});
        }).show();
    }
    private Spinner choices(LinearLayout fields,String title,String[] values,int selection){
        fields.addView(text(title,12));Spinner spinner=new Spinner(this);spinner.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,values));spinner.setSelection(selection);fields.addView(spinner);return spinner;
    }
    private void convertRender(JSONObject asset){
        if(pendingRender!=null){notice("请等待当前页面转换完成");return;}
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(24),dp(12),dp(24),0);
        fields.addView(text("生成当前账号的新副本，保留原件。仅使用静态页面内容，脚本和外部资源不加载。\nPDF 按屏幕图像分页为 A4，文字不可选择，打印专用 CSS 不生效。图片最多 1600 万像素，输入上限 2 MiB。",13));
        String kind=RenderTasks.kind(asset);Spinner format=choices(fields,"目标格式",RenderTasks.formats(kind).toArray(new String[0]),0);
        Spinner width=choices(fields,"排版 / 图片宽度（像素）",new String[]{"640","1280","2048","4096"},1);
        ScrollView scroll=new ScrollView(this);scroll.addView(fields);
        new AlertDialog.Builder(this).setTitle("页面转换副本").setView(scroll).setNegativeButton("取消",null).setPositiveButton("开始转换",(d,w)->{
            String output=String.valueOf(format.getSelectedItem());int pixels=new int[]{640,1280,2048,4096}[width.getSelectedItemPosition()];
            task(()->{account();pendingRender=RenderTasks.prepare(getCacheDir(),ledger,asset.optString("id"),output,pixels,90,accountName,this::available);if(!available()){RenderTasks.cleanup(getCacheDir(),pendingRender.getString("task"));pendingRender=null;throw new IOException("转换已取消");}},()->{
                try{renderLaunched=true;startActivityForResult(new Intent(this,AssetRenderActivity.class).putExtra("task",pendingRender.optString("task")),12);}
                catch(RuntimeException e){renderLaunched=false;renderResult(RESULT_CANCELED,new Intent().putExtra("error","无法打开本机转换窗口"));}
            });
        }).show();
    }
    private void renderResult(int result,Intent data){
        JSONObject pending=pendingRender;pendingRender=null;renderLaunched=false;
        if(pending==null){notice("转换已中断，原文件保留，可以重新转换");return;}
        enqueue(()->{
            try{
                account();if(ledger==null)ledger=new AssetLedger(getFilesDir(),accountId);
                if(result!=RESULT_OK||data==null||!pending.getString("task").equals(data.getStringExtra("task")))throw new IOException(data==null?"转换已取消，原件保留":data.getStringExtra("error")==null?"转换未完成，原件保留":data.getStringExtra("error"));
                RenderedConversions.accept(this,ledger,pending,this::available);
            }finally{try{RenderTasks.cleanup(getCacheDir(),pending.getString("task"));}finally{if(ledger!=null)records=ledger.list();}}
        },()->{render();notice("转换副本已归档，原文件未修改");});
    }
    private void convertPdf(JSONObject asset){
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(24),dp(12),dp(24),0);
        fields.addView(text("每个选中页生成一个副本，保留原件。支持 1,3-5，最多 20 个不同页码；已成功生成的页在中断后仍保留。",13));
        EditText pages=new EditText(this);pages.setText("1");pages.setSingleLine(true);pages.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(256)});fields.addView(text("页码",12));fields.addView(pages);
        Spinner format=choices(fields,"目标格式",new String[]{"PNG","JPEG"},0),width=choices(fields,"图片宽度（像素）",new String[]{"640","1280","2048","4096"},1);
        ScrollView scroll=new ScrollView(this);scroll.addView(fields);
        new AlertDialog.Builder(this).setTitle("PDF 页面转图片").setView(scroll).setNegativeButton("取消",null).setPositiveButton("开始转换",(d,w)->{
            String selected=pages.getText().toString(),output=String.valueOf(format.getSelectedItem());int pixels=new int[]{640,1280,2048,4096}[width.getSelectedItemPosition()];
            task(()->{account();try{RenderedConversions.pdfPages(this,ledger,asset.optString("id"),PageSelection.parse(selected),output,pixels,90,this::available);}finally{records=ledger.list();}},()->{render();notice("PDF 图片副本已归档，原文件未修改");});
        }).show();
    }
    private void convertDocument(JSONObject asset){
        String format=DocumentConversions.formats(asset).get(0);
        LinearLayout fields=new LinearLayout(this);fields.setOrientation(LinearLayout.VERTICAL);fields.setPadding(dp(24),dp(12),dp(24),0);
        String detail=format.equals("JSON")?"保留每一列的文本值。表头不能为空或重复，各行列数必须一致。":format.equals("CSV")?"需要字段一致的非空对象数组，不接受嵌套对象或数组。保留数值文本，公式前缀加单引号；null 输出为空单元格。":"转换标题、列表、代码块、表格和任务列表。原始 HTML 标签作为文本显示，脚本和外部资源不加载。";
        fields.addView(text("生成 "+format+" 新副本并归档，原文件不变。\n\n"+detail+"\n\n"+(format.equals("HTML")?"Markdown 上限 2 MiB。":"原文件上限 8 MiB、5 万行、20 万单元格。")+"转换结果上限 16 MiB。",13));
        Spinner delimiter=new Spinner(this);
        if(format.equals("JSON")){
            fields.addView(text("CSV 分隔符",12));delimiter.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,new String[]{"自动识别","逗号 ,","制表符 Tab","分号 ;","竖线 |"}));fields.addView(delimiter);
        }
        new AlertDialog.Builder(this).setTitle("转换为 "+format).setView(fields).setNegativeButton("取消",null).setPositiveButton("开始转换",(d,w)->{
            Character separator=delimiter.getSelectedItemPosition()<=0?null:new char[]{',','\t',';','|'}[delimiter.getSelectedItemPosition()-1];
            task(()->{account();DocumentConversions.convert(getCacheDir(),ledger,asset.optString("id"),format,separator,this::available);records=ledger.list();},()->{render();notice("转换副本已归档，原文件未修改");});
        }).show();
    }
    private void showSkill(JSONObject skill){
        try{String prompt=SkillCatalog.prompt(skill);
            new AlertDialog.Builder(this).setTitle(skill.getString("name")).setMessage(prompt)
                .setNeutralButton("交给 GPT",(d,w)->openHandoff(Collections.emptyList(),skill.optString("id")))
                .setNegativeButton("关闭",null).setPositiveButton("复制指令",(d,w)->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("Skill 任务",prompt));notice("指令已复制");}).show();
        }catch(Exception e){notice("无法读取 Skill");}
    }
    private TextView capabilityTab(String label,String kind){
        TextView tab=text(label,14);tab.setTag(kind);tab.setGravity(Gravity.CENTER);tab.setMinHeight(StudioTypography.controlHeight(this));tab.setPadding(dp(8),dp(8),dp(8),dp(8));tab.setClickable(true);tab.setFocusable(true);tab.setBackgroundResource(android.R.drawable.list_selector_background);
        tab.setOnClickListener(v->{if(mode.equals(kind))return;mode=kind;restoreLibraryPosition=false;search.setText("");render();});return tab;
    }
    private void showAgent(JSONObject role){
        try{String prompt=role.getString("instructions");new AlertDialog.Builder(this).setTitle(role.getString("name")).setMessage(prompt)
            .setNeutralButton("交给 GPT",(d,w)->openHandoff(Collections.emptyList(),"",role.optString("id")))
            .setNegativeButton("关闭",null).setPositiveButton("复制指令",(d,w)->{((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("角色指令",prompt));notice("指令已复制");}).show();
        }catch(Exception error){notice("无法读取角色定义");}
    }
    private interface Work {void run() throws Exception;}
    private void openHandoff(List<String> initial,String skillId){openHandoff(initial,skillId,"");}
    private void openHandoff(List<String> initial,String skillId,String agentId){
        final WorkspaceState[] snapshot=new WorkspaceState[1];final SkillCatalog[] catalog=new SkillCatalog[1];final List<JSONObject> files=new ArrayList<>();
        task(() -> {
            snapshot[0] = WorkspaceFiles.read(getFilesDir());
            snapshot[0].find(accountId);
            catalog[0] = SkillCatalog.packaged(getAssets());
            files.addAll(new AssetLedger(getFilesDir(), accountId).list());
            Set<String> ready = new HashSet<>();
            for (JSONObject file : files) {
                if ("ready".equals(file.optString("status")) && !file.optBoolean("trashed")) ready.add(file.optString("id"));
            }
            if (!ready.containsAll(initial)) throw new IOException("所选文件已改变，请返回资产页重新选择");
        }, () -> {
            try{if(handoffDialog!=null)handoffDialog.close();handoffDialog=new HandoffDialog(this,snapshot[0],accountId,catalog[0],files,initial,skillId,agentId);}catch(Exception e){notice("无法准备任务，请检查账号和资产库");}
        });
    }
    private void mutate(Work work){task(()->{account();work.run();records=ledger.list();},this::render);}
    private void task(Work work,Runnable success){
        if(busy){notice("请等待当前操作完成");return;}enqueue(work,success);
    }
    private void enqueue(Work work,Runnable success){
        if(executor.isShutdown())return;pendingTasks++;busy=true;subtitle.setText(accountName+" · 正在处理…");
        executor.execute(()->{String error=null;try{work.run();}catch(Exception e){error=e.getMessage()==null?"操作未完成":e.getMessage();}String message=error;
            runOnUiThread(()->{pendingTasks--;busy=pendingTasks>0;if(isFinishing()||isDestroyed())return;
                if(message!=null){
                    if ("assets".equals(mode) && ledger != null) render();
                    else if ("assets".equals(mode)) {
                        View empty = root.findViewWithTag("empty-assets");
                        if (empty instanceof TextView) ((TextView) empty).setText(message);
                    }
                    notice(message);
                    subtitle.setText(accountName + " · " + message);
                }else success.run();
                if(busy)subtitle.setText(accountName+" · 正在处理…");
                else reloadDownloadedAssets();
            });
        });
    }
    @Override protected void onSaveInstanceState(Bundle state){if(exportId!=null)state.putString("exportId",exportId);if ("assets".equals(mode) && search!=null && list!=null) {
        state.putString("assetAccount", accountId);
        state.putString("assetTab", assetTab);
        state.putString("assetBatch", batchId);
        state.putString("assetQuery", search.getText().toString());
        state.putInt("assetPosition", list.getFirstVisiblePosition());
    }if(!mode.equals("assets")&&search!=null&&list!=null){state.putString("libraryAccount",accountId);state.putString("libraryMode",mode);state.putString("libraryQuery",search.getText().toString());state.putInt("libraryPosition",list.getFirstVisiblePosition());}if(pendingRender!=null){state.putString("pendingRender",pendingRender.toString());state.putBoolean("renderLaunched",renderLaunched);}super.onSaveInstanceState(state);}
    private Button button(String label){Button v=new Button(this);StudioTypography.button(v);v.setText(label);v.setBackgroundTintList(android.content.res.ColorStateList.valueOf(GRAY));return v;}
    private TextView text(String value,int size){TextView v=new TextView(this);v.setText(value);StudioTypography.text(v,Math.max(14,size));v.setTextColor(INK);return v;}
    private int dp(int value){return Math.round(value*getResources().getDisplayMetrics().density);}
    private String stateName(String value){switch(value){case "ready":return "已归档";case "processing":return "处理中";case "interrupted":return "任务已中断";case "deleting":return "删除未完成";default:return "任务未完成";}}
    private void notice(String value){Toast.makeText(this,value,Toast.LENGTH_LONG).show();}
    @Override protected void onDestroy(){dead=true;if(downloadsView!=null)downloadsView.close();if(handoffDialog!=null)handoffDialog.close();executor.shutdownNow();if(pendingRender!=null&&!renderLaunched&&!isChangingConfigurations())try{RenderTasks.cleanup(getCacheDir(),pendingRender.getString("task"));}catch(Exception ignored){}super.onDestroy();}
}
