package com.forcemind.chatgpt.profiles;

import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.net.Uri;
import android.os.SystemClock;
import android.view.*;
import android.webkit.WebView;
import android.widget.*;
import androidx.test.core.app.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import java.io.*;
import java.nio.file.Files;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.atomic.*;
import org.json.*;
import org.junit.*;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

@android.annotation.TargetApi(29)
@RunWith(AndroidJUnit4.class)
public class WorkbenchTest {
    private Context context;
    private final Map<String,byte[]> original=new HashMap<>();
    private String account,other;
    private static final String[] STATE_FILES={"workspace.json","workspace.json.bak","workspace.json.new","workspace.backup.json","workspace.backup.json.bak","workspace.backup.json.new"};
    @Before public void setup()throws Exception{
        Assume.assumeTrue("Only explicit isolated fixture runs modify account fixtures","true".equals(InstrumentationRegistry.getArguments().getString("fixtureMode")));
        Assume.assumeTrue(android.os.Build.VERSION.SDK_INT>=29);
        context=ApplicationProvider.getApplicationContext();assertTrue(context.getPackageName().endsWith(".debug"));
        for(String name:STATE_FILES){File f=new File(context.getFilesDir(),name);if(f.isFile())original.put(name,Files.readAllBytes(f.toPath()));}
        WorkspaceState state=WorkspaceState.fresh();account=state.current().id;state.current().name="本地验收账号";
        other=state.addAccount("另一个测试账号","fixture@example.test",WorkspaceState.COLORS[1]).id;
        new StateStore(context.getFilesDir()).save(state);
    }
    @After public void restore()throws Exception{
        if(context==null)return;
        for(String name:STATE_FILES){File f=new File(context.getFilesDir(),name);if(original.containsKey(name))Files.write(f.toPath(),original.get(name));else Files.deleteIfExists(f.toPath());}
    }
    private Intent screen(Class<?> activity){return new Intent(context,activity).putExtra(AssetWorkbenchActivity.ACCOUNT,account);}
    private interface Condition{boolean value()throws Exception;}
    private void until(Condition condition)throws Exception{
        until(20000,condition);
    }
    private void until(long milliseconds,Condition condition)throws Exception{
        long stop=SystemClock.elapsedRealtime()+milliseconds;while(SystemClock.elapsedRealtime()<stop){if(condition.value())return;SystemClock.sleep(150);}fail("Native fixture did not become ready");
    }
    private <T extends View>T find(View root,Class<T> type){
        if(type.isInstance(root))return type.cast(root);
        if(root instanceof ViewGroup){ViewGroup group=(ViewGroup)root;for(int i=0;i<group.getChildCount();i++){T result=find(group.getChildAt(i),type);if(result!=null)return result;}}
        return null;
    }
    private void screenshot(String name)throws Exception{
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();SystemClock.sleep(500);
        AtomicReference<android.view.accessibility.AccessibilityNodeInfo> active=new AtomicReference<>();
        until(()->{active.set(InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow());return active.get()!=null;});
        assertEquals(context.getPackageName(),String.valueOf(active.get().getPackageName()));
        Bitmap image=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();assertNotNull(image);
        ContentValues values=new ContentValues();
        String filename=name.replace(".png","-"+image.getWidth()+"x"+image.getHeight()+".png");
        values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME,filename);
        values.put(android.provider.MediaStore.Downloads.MIME_TYPE,"image/png");
        values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS+"/ProfilesFixtureEvidence");
        values.put(android.provider.MediaStore.Downloads.IS_PENDING,1);
        Uri destination=context.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);assertNotNull(destination);
        try(OutputStream output=context.getContentResolver().openOutputStream(destination)){assertNotNull(output);assertTrue(image.compress(Bitmap.CompressFormat.PNG,100,output));}
        values.clear();values.put(android.provider.MediaStore.Downloads.IS_PENDING,0);context.getContentResolver().update(destination,values,null,null);image.recycle();

    }
    private String htmlBody(ActivityScenario<AssetPreviewActivity> scene,String shot)throws Exception{
        AtomicBoolean ready=new AtomicBoolean();until(()->{scene.onActivity(a->{WebView web=a.getWindow().getDecorView().findViewWithTag("asset-html-preview");ready.set(web!=null&&web.getProgress()==100&&!web.getSettings().getJavaScriptEnabled()&&!web.getSettings().getAllowFileAccess()&&!web.getSettings().getAllowContentAccess());});return ready.get();});
        screenshot(shot);
        AtomicReference<String> body=new AtomicReference<>();AtomicBoolean authorScriptRan=new AtomicBoolean(true);
        // Evaluate only after asserting and capturing the production static page.
        scene.onActivity(a->{WebView web=a.getWindow().getDecorView().findViewWithTag("asset-html-preview");web.getSettings().setJavaScriptEnabled(true);web.evaluateJavascript("JSON.stringify({body:document.body ? document.body.innerText : '',ran:window.shouldNotExecute===true})",value->{web.getSettings().setJavaScriptEnabled(false);try{JSONObject result=new JSONObject(String.valueOf(new JSONTokener(value).nextValue()));authorScriptRan.set(result.getBoolean("ran"));body.set(result.getString("body"));}catch(JSONException e){body.set("Invalid DOM result: "+value);}});});
        until(()->body.get()!=null);assertFalse("HTML author script executed",authorScriptRan.get());return body.get();
    }
    private byte[] libraryZIP() throws Exception {
        String messages="{\"id\":\"test-one\",\"workspace_id\":\"team\",\"title\":\"合成资料标题\",\"current_node\":\"b\",\"mapping\":{"
            +"\"root\":{\"parent\":null,\"message\":{\"role\":\"user\",\"content\":\"测试问题\"}},"
            +"\"a\":{\"parent\":\"root\",\"message\":{\"role\":\"assistant\",\"content\":\"左侧内容样例\"}},"
            +"\"b\":{\"parent\":\"root\",\"message\":{\"role\":\"assistant\",\"content\":\"右侧内容样例\","
            +"\"attachments\":[{\"id\":\"file-fixture\",\"name\":\"本地报告.txt\",\"mime_type\":\"text/plain\"},{\"id\":\"file-other\",\"name\":\"缺失文件\"}]}}}}";
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(java.util.zip.ZipOutputStream zip=new java.util.zip.ZipOutputStream(bytes)){
            zip.putNextEntry(new java.util.zip.ZipEntry("conversations.json"));
            zip.write(("["+messages+","+messages.replace("team","second")+ ",{}]").getBytes(StandardCharsets.UTF_8));zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("file-fixture-notes.txt"));
            zip.write("合成附件正文".getBytes(StandardCharsets.UTF_8));zip.closeEntry();
        }
        return bytes.toByteArray();
    }
    private ConversationArchive inspectLibrary(byte[] bytes)throws Exception{
        ConversationArchive source=new ConversationArchive(context);
        source.add("example.zip",new ByteArrayInputStream(bytes));source.finish();return source;
    }
    private boolean libraryText(View root,String expected){
        if(root instanceof TextView&&expected.contentEquals(((TextView)root).getText())&&root.isShown())return true;
        if(root instanceof ViewGroup){
            ViewGroup group=(ViewGroup)root;
            for(int i=0;i<group.getChildCount();i++)if(libraryText(group.getChildAt(i),expected))return true;
        }
        return false;
    }
    @Test public void conversationLibraryResumesIsolatesAndLocatesBranches()throws Exception{
        byte[] sample=libraryZIP();
        WorkspaceState workspace=WorkspaceFiles.read(context.getFilesDir());
        String owner=workspace.current().id;
        assertEquals(other,owner);
        try(ConversationVault vault=new ConversationVault(context,owner);ConversationArchive source=inspectLibrary(sample)){
            assertEquals(3,source.rows.size());assertTrue(vault.catalog().isEmpty());
            JSONObject first=vault.next(source,vault.prepare(source));
            assertEquals(1,first.getInt("added"));vault.stop(first,false);
        }
        try(ConversationVault vault=new ConversationVault(context,owner);ConversationArchive source=inspectLibrary(sample)){
            JSONObject task=vault.prepare(source);assertEquals(1,task.getInt("cursor"));
            while(task.getInt("cursor")<source.rows.size())task=vault.next(source,task);
            assertEquals("done",vault.latest().getString("stage"));assertEquals(2,task.getInt("added"));
            assertEquals(1,task.getInt("failed"));assertEquals(2,task.getInt("missing"));
            ConversationSearch query=new ConversationSearch("左侧","team","assistant","","",true,0);
            query.run(vault,vault.catalog(),()->false);assertEquals(1,query.total);
            String id=query.hits.get(0).summary.getString("id");JSONObject c=vault.read(id);
            assertEquals("a",ConversationRecord.locate(c,query.hits.get(0).message));
            assertEquals("b",c.getString("current"));
            JSONObject file=ConversationRecord.branch(c,"b").get(1).getJSONArray("files").getJSONObject(0);
            assertEquals("合成附件正文",new String(vault.preview(id,file),StandardCharsets.UTF_8));
            vault.tag(id,"本地标签",true);
            JSONObject repeat=vault.next(source,vault.prepare(source));assertEquals(1,repeat.getInt("skipped"));
            assertTrue(ConversationSearch.labels(vault.read(id)).contains("本地标签"));
            try{new ConversationVault(context,account).close();fail("Inactive account opened");}catch(IOException expected){}
        }
        byte[] encrypted=Files.readAllBytes(new File(context.getNoBackupFilesDir(),"library-"+owner+".db").toPath());
        for(String value:new String[]{"合成资料标题","本地报告.txt","合成附件正文","本地标签","左侧内容样例"})
            assertFalse(new String(encrypted,StandardCharsets.UTF_8).contains(value));
        Intent open=new Intent(context,ConversationLibraryActivity.class).putExtra("libraryOwner",owner)
                .putExtra("libraryStore",workspace.current().storageId);
        try(ActivityScenario<ConversationLibraryActivity> scene=ActivityScenario.launch(open)){
            AtomicBoolean ready=new AtomicBoolean();
            until(()->{scene.onActivity(a->{
                ListView list=find(a.getWindow().getDecorView(),ListView.class);
                ready.set(list!=null&&list.getCount()>0&&list.getChildCount()>0);
            });return ready.get();});
            scene.onActivity(a->{
                EditText search=find(a.getWindow().getDecorView(),EditText.class);search.setText("左侧");
            });
            until(()->{scene.onActivity(a->ready.set(libraryText(a.getWindow().getDecorView(),"左侧内容样例")));return ready.get();});
            scene.onActivity(a->{
                ListView list=find(a.getWindow().getDecorView(),ListView.class);
                assertTrue(list.performItemClick(list.getChildAt(0),0,0));
            });
            until(()->{scene.onActivity(a->ready.set(libraryText(a.getWindow().getDecorView(),"1 / 2")));return ready.get();});
            scene.onActivity(a->{
                View root=a.getWindow().getDecorView();assertTrue(libraryText(root,"左侧内容样例"));
                assertFalse(libraryText(root,"右侧内容样例"));
                a.getOnBackPressedDispatcher().onBackPressed();
                assertEquals("左侧",find(root,EditText.class).getText().toString());
            });
        }
        workspace.activeAccount=account;new StateStore(context.getFilesDir()).save(workspace);
        try(ConversationVault empty=new ConversationVault(context,account)){assertTrue(empty.catalog().isEmpty());}
        try{ConversationLibraryActivity.openTab(workspace,owner,open.putExtra("libraryConversation","test-one"));fail("Changed owner");}
        catch(IllegalStateException expected){}
    }

    private void tapNative(String label)throws Exception{
        until(()->{
            android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
            if(root==null)return false;assertEquals(context.getPackageName(),String.valueOf(root.getPackageName()));
            for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(label)){
                if(!label.contentEquals(node.getText()==null?"":node.getText()))continue;
                if(!node.isVisibleToUser()){node.performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());return false;}
                tapNode(node);return true;
            }
            return false;
        });
    }
    private void selectNativeFile(String label)throws Exception{
        until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;
            for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(label))if(label.contentEquals(node.getText()==null?"":node.getText())){
                if(node.isChecked())return true;assertTrue("File checkbox action unavailable: "+label,node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK));return true;
            }return false;
        });
        until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(label))if(label.contentEquals(node.getText()==null?"":node.getText())&&node.isChecked())return true;return false;});
    }
    private void tapNode(android.view.accessibility.AccessibilityNodeInfo node){
        Rect bounds=new Rect();node.getBoundsInScreen(bounds);assertFalse(bounds.isEmpty());long down=SystemClock.uptimeMillis();
        MotionEvent press=MotionEvent.obtain(down,down,MotionEvent.ACTION_DOWN,bounds.exactCenterX(),bounds.exactCenterY(),0);press.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try{assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(press,true));}finally{press.recycle();}
        SystemClock.sleep(80);MotionEvent release=MotionEvent.obtain(down,SystemClock.uptimeMillis(),MotionEvent.ACTION_UP,bounds.exactCenterX(),bounds.exactCenterY(),0);release.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try{assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(release,true));}finally{release.recycle();}
    }
    private void spinnerNodes(android.view.accessibility.AccessibilityNodeInfo node,List<android.view.accessibility.AccessibilityNodeInfo> found){
        if("android.widget.Spinner".equals(String.valueOf(node.getClassName())))found.add(node);
        for(int i=0;i<node.getChildCount();i++){android.view.accessibility.AccessibilityNodeInfo child=node.getChild(i);if(child!=null)spinnerNodes(child,found);}
    }
    private void chooseFormat(String label)throws Exception{
        chooseSpinner(0,label);
    }
    private void chooseSpinner(int index,String label)throws Exception{
        AtomicReference<Rect> previous=new AtomicReference<>();
        try{
            until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;assertEquals(context.getPackageName(),String.valueOf(root.getPackageName()));List<android.view.accessibility.AccessibilityNodeInfo> found=new ArrayList<>();spinnerNodes(root,found);if(found.size()<=index||!found.get(index).isEnabled())return false;if(!found.get(index).isVisibleToUser()){found.get(index).performAction(android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction.ACTION_SHOW_ON_SCREEN.getId());return false;}Rect bounds=new Rect();found.get(index).getBoundsInScreen(bounds);Rect old=previous.getAndSet(bounds);if(bounds.isEmpty()||!bounds.equals(old))return false;tapNode(found.get(index));return true;});tapNative(label);
            until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;List<android.view.accessibility.AccessibilityNodeInfo> found=new ArrayList<>();spinnerNodes(root,found);if(found.size()<=index)return false;for(android.view.accessibility.AccessibilityNodeInfo text:found.get(index).findAccessibilityNodeInfosByText(label))if(label.contentEquals(text.getText()==null?"":text.getText()))return true;return false;});
        }catch(AssertionError error){try{screenshot("android-spinner-failed-"+index+".png");}catch(Exception ignored){}throw new AssertionError("Native spinner selection failed: "+label,error);}
    }
    private JSONObject throughRenderMenu(ActivityScenario<AssetWorkbenchActivity> scene,AssetLedger ledger,JSONObject source,String format)throws Exception{
        String id=source.getString("id");AtomicBoolean ready=new AtomicBoolean();
        until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);ready.set(list.getAdapter()!=null&&list.getAdapter().getCount()==ledgerSize(ledger));});return ready.get();});
        scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);for(int i=0;i<list.getAdapter().getCount();i++)if(((JSONObject)list.getAdapter().getItem(i)).optString("id").equals(id)){assertTrue(list.performItemClick(list.getChildAt(i),i,list.getAdapter().getItemId(i)));return;}fail("Source asset not visible");});
        tapNative("转换格式");if(ConversionType.of(source).equals("markdown"))tapNative("PDF");
        String initial=ConversionType.of(source).equals("pdf")?"PNG":RenderTasks.formats(RenderTasks.kind(source)).get(0);if(!format.equals(initial))chooseFormat(format);
        Set<String> before=new HashSet<>();for(JSONObject row:ledger.list())before.add(row.getString("id"));tapNative("开始转换");
        String mime=format.equals("PDF")?"application/pdf":"image/"+(format.equals("JPEG")?"jpeg":format.toLowerCase(Locale.ROOT));
        try{until(90000,()->ledger.list().stream().anyMatch(a->!before.contains(a.optString("id"))&&id.equals(a.optString("parentId"))&&a.optString("status").equals("ready")&&a.optString("mime").equals(mime)));}
        catch(AssertionError error){AtomicReference<String> text=new AtomicReference<>();scene.onActivity(a->text.set(viewText(a.getWindow().getDecorView())));screenshot("android-render-failed-"+format+".png");throw new AssertionError("Render result missing: "+text.get(),error);}
        return ledger.list().stream().filter(a->!before.contains(a.optString("id"))&&id.equals(a.optString("parentId"))&&a.optString("mime").equals(mime)).findFirst().get();
    }
    private String viewText(View root){StringBuilder result=new StringBuilder();if(root instanceof TextView)result.append(((TextView)root).getText()).append('\n');if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++)result.append(viewText(((ViewGroup)root).getChildAt(i)));return result.toString();}
    private int ledgerSize(AssetLedger ledger){try{return ledger.list().size();}catch(Exception e){throw new RuntimeException(e);}}
    private void rendererExits()throws Exception{
        until(()->{try(android.os.ParcelFileDescriptor descriptor=InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand("pidof "+context.getPackageName()+":asset_renderer");InputStream input=new android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor)){return input.read()==-1;}});
    }
    private void encodedEvidence(String name,String mime,InputStream input)throws Exception{
        android.util.DisplayMetrics metrics=context.getResources().getDisplayMetrics();int dot=name.lastIndexOf('.');String filename=name.substring(0,dot)+"-"+metrics.widthPixels+"x"+metrics.heightPixels+name.substring(dot);
        ContentValues values=new ContentValues();values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME,filename);values.put(android.provider.MediaStore.Downloads.MIME_TYPE,mime);values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS+"/ProfilesFixtureEvidence");values.put(android.provider.MediaStore.Downloads.IS_PENDING,1);
        Uri uri=context.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);assertNotNull(uri);
        try(OutputStream out=context.getContentResolver().openOutputStream(uri)){assertNotNull(out);byte[] buffer=new byte[32768];int n;while((n=input.read(buffer))!=-1)out.write(buffer,0,n);}
        values.clear();values.put(android.provider.MediaStore.Downloads.IS_PENDING,0);context.getContentResolver().update(uri,values,null,null);
    }
    private void assetEvidence(AssetLedger ledger,JSONObject asset,String name)throws Exception{try(InputStream input=Files.newInputStream(ledger.verifiedFile(asset.getString("id")).toPath())){encodedEvidence(name,asset.getString("mime"),input);}}
    private void tapBatchControl(String label) throws Exception {
        tapNative(label);
        InstrumentationRegistry.getInstrumentation().getUiAutomation().waitForIdle(350, 10000);
    }

    @Test public void downloadEntryAndManualBatchKeepTheAccountAndPrepareAllFiles() throws Exception {
        AssetLedger ledger = new AssetLedger(context.getFilesDir(), account);
        String first = ledger.importCopy(new ByteArrayInputStream(new byte[]{1}), "group-a.txt", "text/plain", "download", null).getString("id");
        String second = ledger.importCopy(new ByteArrayInputStream(new byte[]{2}), "group-b.txt", "text/plain", "download", null).getString("id");
        AssetLedger otherLedger = new AssetLedger(context.getFilesDir(), other);
        String privateFile = otherLedger.importCopy(new ByteArrayInputStream(new byte[]{3}), "other-only.txt", "text/plain", "download", null).getString("id");

        Intent intent = screen(AssetWorkbenchActivity.class).putExtra("assetDownloads", true);
        try (ActivityScenario<AssetWorkbenchActivity> scene = ActivityScenario.launch(intent)) {
            until(() -> {
                android.view.accessibility.AccessibilityNodeInfo root = InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
                if (root == null) return false;
                for (android.view.accessibility.AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByText("还没有下载任务")) {
                    if (node.isVisibleToUser()) return true;
                }
                return false;
            });
            TransferTracker tracker=TransferTracker.get(context);
            String operation=WorkspaceState.id();
            AtomicReference<TransferTracker.Task> task=new AtomicReference<>();
            AtomicBoolean cancelled=new AtomicBoolean(false);
            scene.onActivity(activity->{
                task.set(tracker.begin(account,operation,"partial.zip",100,null,()->cancelled.set(true)));
                task.get().progress(64,100);
            });
            tapBatchControl("暂停");
            scene.onActivity(activity->assertTrue(task.get().snapshot().canResume));
            tapBatchControl("继续");
            scene.onActivity(activity->{
                assertTrue(task.get().snapshot().canPause);
                assertFalse(tracker.cancelTransfer(other,operation));
                assertTrue(tracker.cancelTransfer(account,operation));
                assertTrue(cancelled.get());
                tracker.finish(task.get(),null,false,null);
            });
            tapBatchControl("未分类");
            tapBatchControl("group-a.txt");
            tapBatchControl("归入生成批次");
            tapBatchControl("新建批次");
            // Both the picker and the confirmation have a Cancel button.
            until(() -> {
                android.view.accessibility.AccessibilityNodeInfo root = InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
                return root != null && !root.findAccessibilityNodeInfosByText("确认归组").isEmpty();
            });
            visibleDialogButton("取消");
            tapBatchControl("取消");
            assertTrue(ledger.get(first).optString("batchId").isEmpty());

            tapBatchControl("group-a.txt");
            tapBatchControl("归入生成批次");
            tapBatchControl("新建批次");
            tapBatchControl("确认归组");
            until(() -> !ledger.get(first).optString("batchId").isEmpty());
            tapBatchControl("未分类");
            tapBatchControl("group-b.txt");
            tapBatchControl("归入生成批次");
            tapBatchControl("group-a.txt · 1 个文件");
            tapBatchControl("确认归组");
            until(() -> ledger.get(first).optString("batchId").equals(ledger.get(second).optString("batchId")));

            tapBatchControl("整组交给 GPT");
            until(() -> {
                android.view.accessibility.AccessibilityNodeInfo root = InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();
                if (root == null || root.findAccessibilityNodeInfosByText("选择附件（2）").isEmpty()) return false;
                assertTrue(root.findAccessibilityNodeInfosByText("other-only.txt").isEmpty());
                return true;
            });
            visibleDialogButton("新建对话并发送");
            tapBatchControl("取消");
        }

        assertTrue(otherLedger.get(privateFile).optString("batchId").isEmpty());
        assertArrayEquals(new byte[]{1}, Files.readAllBytes(ledger.verifiedFile(first).toPath()));
        assertArrayEquals(new byte[]{2}, Files.readAllBytes(ledger.verifiedFile(second).toPath()));
    }

    @Test public void websiteShowsActualNativeAssetsWithExplicitDemoFiles()throws Exception{
        WorkspaceState state=new StateStore(context.getFilesDir()).load();state.current().name="演示账号";new StateStore(context.getFilesDir()).save(state);
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
            Intent documents=new Intent();documents.setClipData(ClipData.newUri(context.getContentResolver(),"demo",Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/html")));
            documents.getClipData().addItem(new ClipData.Item(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/image")));
            documents.getClipData().addItem(new ClipData.Item(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/pdf")));
            scene.onActivity(a->a.onActivityResult(10,Activity.RESULT_OK,documents));
            until(()->new AssetLedger(context.getFilesDir(),account).list().size()==3);
            AtomicInteger count=new AtomicInteger();until(()->{scene.onActivity(a->count.set(find(a.getWindow().getDecorView(),ListView.class).getAdapter().getCount()));return count.get()==3;});
            SystemClock.sleep(4000); // Wait for the import toast to disappear.
            screenshot("android-website-assets.png");
        }
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class).putExtra("skills",true))){
            AtomicInteger count=new AtomicInteger();until(()->{scene.onActivity(a->count.set(find(a.getWindow().getDecorView(),ListView.class).getAdapter()==null?0:find(a.getWindow().getDecorView(),ListView.class).getAdapter().getCount()));return count.get()==121;});
            screenshot("android-website-skills.png");
        }
    }
    @Test public void realDocumentUrisImportToTheInitiatingAccountAndPreviewAllThreeKinds()throws Exception{
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
            // Deliver the real provider result immediately, also testing the initial-load queue.
            Intent documents=new Intent();documents.setClipData(ClipData.newUri(context.getContentResolver(),"fixture",Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/html")));
            documents.getClipData().addItem(new ClipData.Item(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/image")));
            documents.getClipData().addItem(new ClipData.Item(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/pdf")));
            scene.onActivity(a->a.onActivityResult(10,Activity.RESULT_OK,documents));
            until(()->{List<JSONObject> rows=new AssetLedger(context.getFilesDir(),account).list();return rows.size()==3&&rows.stream().allMatch(a->"ready".equals(a.optString("status")));});
            assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());
            AtomicInteger count=new AtomicInteger();until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);count.set(list.getAdapter()==null?-1:list.getAdapter().getCount());});return count.get()==3;});
            screenshot("android-assets-native.png");
        }
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);
        for(JSONObject asset:ledger.list()){
            Intent preview=screen(AssetPreviewActivity.class).putExtra("asset",asset.getString("id"));
            try(ActivityScenario<AssetPreviewActivity> scene=ActivityScenario.launch(preview)){
                if(asset.getString("mime").equals("text/html")){
                    String body=htmlBody(scene,"android-html-preview.png");assertTrue("Actual HTML body: "+body,body.contains("本地 HTML 预览"));
                }else{
                    AtomicBoolean ready=new AtomicBoolean();until(()->{scene.onActivity(a->{ImageView image=find(a.getWindow().getDecorView(),ImageView.class);ready.set(image!=null&&image.getDrawable() instanceof BitmapDrawable);});return ready.get();});
                    if(asset.getString("mime").equals("image/png"))scene.onActivity(a->{Bitmap image=((BitmapDrawable)find(a.getWindow().getDecorView(),ImageView.class).getDrawable()).getBitmap();assertEquals(8,image.getWidth());assertEquals(6,image.getHeight());});
                    screenshot(asset.getString("mime").equals("application/pdf")?"android-pdf-preview.png":"android-image-preview.png");
                }
            }
        }
    }
    @Test public void allProjectSkillsAreVisibleAndNativeSearchFiltersThem()throws Exception{
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class).putExtra("skills",true))){
            AtomicInteger count=new AtomicInteger();
            until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);count.set(list.getAdapter()==null?-1:list.getAdapter().getCount());});return count.get()==121;});
            screenshot("android-skills-native.png");scene.onActivity(a->find(a.getWindow().getDecorView(),EditText.class).setText("HTML"));
            until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);count.set(list.getAdapter().getCount());});return count.get()>0&&count.get()<121;});
            tapNative("智能体 32");until(()->{scene.onActivity(a->count.set(find(a.getWindow().getDecorView(),ListView.class).getAdapter().getCount()));return count.get()==32;});
            scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);for(int i=0;i<32;i++)assertEquals(i<24,((JSONObject)list.getAdapter().getItem(i)).optBoolean("internetPriority"));});screenshot("android-agents-native.png");
            scene.onActivity(a->find(a.getWindow().getDecorView(),EditText.class).setText("资料研究员"));until(()->{scene.onActivity(a->count.set(find(a.getWindow().getDecorView(),ListView.class).getAdapter().getCount()));return count.get()==1;});scene.recreate();
            until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);count.set(list.getAdapter()==null?-1:list.getAdapter().getCount());});return count.get()==1;});scene.onActivity(a->{assertTrue(a.getWindow().getDecorView().findViewWithTag("agents").isSelected());assertEquals("资料研究员",find(a.getWindow().getDecorView(),EditText.class).getText().toString());});
            tapNative("Skill 121");until(()->{scene.onActivity(a->count.set(find(a.getWindow().getDecorView(),ListView.class).getAdapter().getCount()));return count.get()==121;});scene.onActivity(a->find(a.getWindow().getDecorView(),EditText.class).setText("baseHash"));
            until(()->{scene.onActivity(a->count.set(find(a.getWindow().getDecorView(),ListView.class).getAdapter().getCount()));return count.get()==1;});scene.onActivity(a->assertEquals("skill-121",((JSONObject)find(a.getWindow().getDecorView(),ListView.class).getAdapter().getItem(0)).optString("id")));screenshot("android-design-skill-native.png");
        }
    }

    @Test public void nativeImageConversionsProduceRealCopiesAndKeepSourceBytes()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);
        JSONObject source;
        try(InputStream input=context.getContentResolver().openInputStream(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/image"))){source=ledger.importCopy(input,"source.png","image/png","import",null);}
        String id=source.getString("id"),hash=source.getString("sha256");
        for(String format:new String[]{"png","jpeg","webp"}){
            JSONObject output=ImageConversions.convert(context,ledger,id,format,0,90,()->WorkspaceFiles.contains(context.getFilesDir(),account));
            assertEquals(id,output.getString("parentId"));assertEquals(account,output.getString("accountId"));assertEquals("conversion",output.getString("source"));
            File file=ledger.verifiedFile(output.getString("id"));Bitmap bitmap=BitmapFactory.decodeFile(file.getPath());assertNotNull(bitmap);assertEquals(8,bitmap.getWidth());assertEquals(6,bitmap.getHeight());bitmap.recycle();
            byte[] bytes=Files.readAllBytes(file.toPath());
            if(format.equals("png")){assertEquals(0x89,bytes[0]&255);assertEquals('P',bytes[1]);}
            if(format.equals("jpeg")){assertEquals(0xff,bytes[0]&255);assertEquals(0xd8,bytes[1]&255);}
            if(format.equals("webp")){assertEquals("RIFF",new String(bytes,0,4,java.nio.charset.StandardCharsets.US_ASCII));assertEquals("WEBP",new String(bytes,8,4,java.nio.charset.StandardCharsets.US_ASCII));}
        }
        assertEquals(hash,ledger.get(id).getString("sha256"));ledger.verifiedFile(id);assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());
    }
    @Test public void nativeDocumentMenuProducesOwnedJsonAndRendersItsActualContent()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);
        byte[] original="code,说明\n00123,移动端文档转换\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        JSONObject source=ledger.importCopy(new ByteArrayInputStream(original),"fixture.csv","text/csv","import",null);
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
            AtomicBoolean ready=new AtomicBoolean();until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);ready.set(list.getAdapter()!=null&&list.getAdapter().getCount()==1);});return ready.get();});
            scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);assertTrue(list.performItemClick(list.getChildAt(0),0,list.getAdapter().getItemId(0)));});
            tapNative("转换格式");screenshot("android-document-conversion.png");tapNative("开始转换");
            until(()->ledger.list().size()==2&&ledger.list().stream().allMatch(a->a.optString("status").equals("ready")));
            screenshot("android-converted-documents.png");
        }
        JSONObject output=ledger.list().stream().filter(a->a.has("parentId")).findFirst().get();
        assertEquals(source.getString("id"),output.getString("parentId"));assertEquals(account,output.getString("accountId"));assertEquals("application/json",output.getString("mime"));
        JSONArray rows=new JSONArray(new String(Files.readAllBytes(ledger.verifiedFile(output.getString("id")).toPath()),java.nio.charset.StandardCharsets.UTF_8));assertEquals("00123",rows.getJSONObject(0).getString("code"));
        assertArrayEquals(original,Files.readAllBytes(ledger.verifiedFile(source.getString("id")).toPath()));assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());
        try(ActivityScenario<AssetPreviewActivity> scene=ActivityScenario.launch(screen(AssetPreviewActivity.class).putExtra("asset",output.getString("id")))){
            AtomicBoolean visible=new AtomicBoolean();until(()->{scene.onActivity(a->visible.set(containsText(a.getWindow().getDecorView(),"00123")));return visible.get();});screenshot("android-json-preview.png");
        }
    }
    private boolean containsText(View root,String text){
        if(root instanceof TextView&&((TextView)root).getText().toString().contains(text))return true;
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++)if(containsText(((ViewGroup)root).getChildAt(i),text))return true;
        return false;
    }
    @Test public void markdownConvertsToRealStaticHtmlAndPreviewShowsItsBody()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);
        JSONObject source=ledger.importCopy(new ByteArrayInputStream("# 移动报告\n\n|项目|结果|\n|---|---|\n|文档转换|已完成|\n\n- [x] 保留原件\n\n<script>window.shouldNotExecute=true</script>\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)),"report.md","text/markdown","import",null);
        JSONObject result=DocumentConversions.convert(context.getCacheDir(),ledger,source.getString("id"),"HTML",null,()->WorkspaceFiles.contains(context.getFilesDir(),account));
        String html=new String(Files.readAllBytes(ledger.verifiedFile(result.getString("id")).toPath()),java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(html.contains("<table>"));assertTrue(html.contains("<h1>移动报告</h1>"));assertFalse(html.contains("<script>"));
        assertEquals(account,result.getString("accountId"));assertEquals(source.getString("id"),result.getString("parentId"));assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());
        try(ActivityScenario<AssetPreviewActivity> scene=ActivityScenario.launch(screen(AssetPreviewActivity.class).putExtra("asset",result.getString("id")))){
            String body=htmlBody(scene,"android-markdown-html-preview.png");assertTrue(body.contains("移动报告"));assertTrue(body.contains("文档转换"));assertTrue(body.contains("已完成"));
        }
    }
    @Test public void wholeHtmlPngAndMultipagePdfContainBothEndsAndKeepOwner()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);String html="<!doctype html><html><head><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><style>html,body{margin:0;padding:0}div{height:1200px}</style></head><body><div style=\"background:#ff0000\"></div><div style=\"background:#0000ff\"></div></body></html>";
        JSONObject source=ledger.importCopy(new ByteArrayInputStream(html.getBytes(java.nio.charset.StandardCharsets.UTF_8)),"long.html","text/html","import",null),png,pdf;
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){png=throughRenderMenu(scene,ledger,source,"PNG");pdf=throughRenderMenu(scene,ledger,source,"PDF");}
        assetEvidence(ledger,png,"android-html-long.png");assetEvidence(ledger,pdf,"android-html-pages.pdf");
        Bitmap image=BitmapFactory.decodeFile(ledger.verifiedFile(png.getString("id")).getPath());assertNotNull(image);assertEquals(1280,image.getWidth());assertTrue("Long document was truncated",image.getHeight()>2000);assertRed(image.getPixel(image.getWidth()/2,image.getHeight()/10));assertBlue(image.getPixel(image.getWidth()/2,image.getHeight()*9/10));int middle=image.getHeight()/2;image.recycle();
        try(android.os.ParcelFileDescriptor descriptor=android.os.ParcelFileDescriptor.open(ledger.verifiedFile(pdf.getString("id")),android.os.ParcelFileDescriptor.MODE_READ_ONLY);android.graphics.pdf.PdfRenderer document=new android.graphics.pdf.PdfRenderer(descriptor)){
            assertTrue("HTML PDF should span multiple pages: "+document.getPageCount(),document.getPageCount()>1);boolean first=pdfHasColor(document,0,true),last=pdfHasColor(document,document.getPageCount()-1,false);assertTrue("First PDF page has no red content",first);assertTrue("Last PDF page has no blue content",last);
            assertPdfPoint(document,middle-137,true);assertPdfPoint(document,middle+137,false);
        }
        assertEquals(source.getString("sha256"),ledger.get(source.getString("id")).getString("sha256"));assertEquals(account,png.getString("accountId"));assertEquals(account,pdf.getString("accountId"));assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());
        try(ActivityScenario<AssetPreviewActivity> scene=ActivityScenario.launch(screen(AssetPreviewActivity.class).putExtra("asset",png.getString("id")))){AtomicBoolean visible=new AtomicBoolean();until(()->{scene.onActivity(a->visible.set(find(a.getWindow().getDecorView(),ImageView.class)!=null));return visible.get();});screenshot("android-html-long-image.png");}rendererExits();
    }
    private void assertRed(int pixel){assertTrue("Expected red",Color.red(pixel)>220&&Color.green(pixel)<35&&Color.blue(pixel)<35);}
    private void assertBlue(int pixel){assertTrue("Expected blue",Color.blue(pixel)>220&&Color.green(pixel)<35&&Color.red(pixel)<35);}
    private void assertPdfPoint(android.graphics.pdf.PdfRenderer pdf,int documentY,boolean red){
        int pagePixels=(int)Math.floor(762d*1280/515),index=documentY/pagePixels;
        try(android.graphics.pdf.PdfRenderer.Page page=pdf.openPage(index)){Bitmap bitmap=Bitmap.createBitmap(595,842,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);int color=bitmap.getPixel(298,(int)Math.round(40+(documentY%pagePixels)*515d/1280));bitmap.recycle();if(red)assertRed(color);else assertBlue(color);}
    }
    private boolean pdfHasColor(android.graphics.pdf.PdfRenderer pdf,int number,boolean red)throws Exception{
        try(android.graphics.pdf.PdfRenderer.Page page=pdf.openPage(number)){Bitmap bitmap=Bitmap.createBitmap(page.getWidth(),page.getHeight(),Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);page.render(bitmap,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);boolean found=false;for(int y=0;y<bitmap.getHeight();y+=8)for(int x=0;x<bitmap.getWidth();x+=8){int p=bitmap.getPixel(x,y);if(red?Color.red(p)>220&&Color.green(p)<35&&Color.blue(p)<35:Color.blue(p)>220&&Color.green(p)<35&&Color.red(p)<35)found=true;}ByteArrayOutputStream bytes=new ByteArrayOutputStream();bitmap.compress(Bitmap.CompressFormat.PNG,100,bytes);bitmap.recycle();encodedEvidence("android-pdf-page-"+number+".png","image/png",new ByteArrayInputStream(bytes.toByteArray()));return found;}
    }
    @Test public void svgFormatsPreserveShapeAlphaAndJpegWhiteBackground()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);String svg="<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"40\" height=\"20\" viewBox=\"0 0 40 20\"><rect x=\"10\" y=\"0\" width=\"20\" height=\"20\" fill=\"#00ff00\"/><script>document.querySelector('rect').setAttribute('fill','#ff0000')</script></svg>";
        JSONObject source=ledger.importCopy(new ByteArrayInputStream(svg.getBytes(java.nio.charset.StandardCharsets.UTF_8)),"shape.svg","image/svg+xml","import",null);
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
            for(String format:new String[]{"PNG","JPEG","WEBP"}){
                JSONObject result=throughRenderMenu(scene,ledger,source,format);assetEvidence(ledger,result,"android-svg-"+format.toLowerCase(Locale.ROOT)+"."+(format.equals("JPEG")?"jpg":format.toLowerCase(Locale.ROOT)));Bitmap image=BitmapFactory.decodeFile(ledger.verifiedFile(result.getString("id")).getPath());assertNotNull(image);assertEquals(1280,image.getWidth());assertEquals(640,image.getHeight());
                int center=image.getPixel(640,320),corner=image.getPixel(5,5);assertTrue(Color.green(center)>220&&Color.red(center)<35&&Color.blue(center)<35);
                if(format.equals("JPEG")){assertTrue(Color.red(corner)>240&&Color.green(corner)>240&&Color.blue(corner)>240);}else assertEquals(0,Color.alpha(corner));image.recycle();
            }
        }
        assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());ledger.verifiedFile(source.getString("id"));rendererExits();
    }
    @Test public void markdownPdfIsRealAndPdfSelectionsUseRequestedPagesWithoutChangingSource()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);JSONObject markdown=ledger.importCopy(new ByteArrayInputStream("# 本地 PDF 报告\n\n|项目|状态|\n|---|---|\n|转换|完成|\n".getBytes(java.nio.charset.StandardCharsets.UTF_8)),"report.md","text/markdown","import",null),converted;
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){converted=throughRenderMenu(scene,ledger,markdown,"PDF");}
        try(android.os.ParcelFileDescriptor descriptor=android.os.ParcelFileDescriptor.open(ledger.verifiedFile(converted.getString("id")),android.os.ParcelFileDescriptor.MODE_READ_ONLY);android.graphics.pdf.PdfRenderer document=new android.graphics.pdf.PdfRenderer(descriptor)){
            assertTrue(document.getPageCount()>=1);try(android.graphics.pdf.PdfRenderer.Page page=document.openPage(0)){Bitmap rendered=Bitmap.createBitmap(595,842,Bitmap.Config.ARGB_8888);rendered.eraseColor(Color.WHITE);page.render(rendered,null,null,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);int ink=0;for(int y=0;y<842;y+=4)for(int x=0;x<595;x+=4)if(Color.red(rendered.getPixel(x,y))<200)ink++;rendered.recycle();assertTrue("Markdown PDF is blank",ink>30);}
        }
        android.graphics.pdf.PdfDocument document=new android.graphics.pdf.PdfDocument();for(int i=0;i<2;i++){android.graphics.pdf.PdfDocument.Page page=document.startPage(new android.graphics.pdf.PdfDocument.PageInfo.Builder(100,100,i+1).create());page.getCanvas().drawColor(i==0?Color.RED:Color.BLUE);document.finishPage(page);}ByteArrayOutputStream bytes=new ByteArrayOutputStream();document.writeTo(bytes);document.close();
        JSONObject source=ledger.importCopy(new ByteArrayInputStream(bytes.toByteArray()),"pages.pdf","application/pdf","import",null);
        List<JSONObject> output=RenderedConversions.pdfPages(context,ledger,source.getString("id"),PageSelection.parse("2,1"),"PNG",640,90,()->WorkspaceFiles.contains(context.getFilesDir(),account));assertEquals(2,output.size());
        for(int i=0;i<2;i++){Bitmap image=BitmapFactory.decodeFile(ledger.verifiedFile(output.get(i).getString("id")).getPath());assertEquals(640,image.getWidth());assertEquals(640,image.getHeight());if(i==0)assertBlue(image.getPixel(320,320));else assertRed(image.getPixel(320,320));image.recycle();assertEquals(source.getString("id"),output.get(i).getString("parentId"));}
        int before=ledger.list().size();assertThrows(Exception.class,()->RenderedConversions.pdfPages(context,ledger,source.getString("id"),Arrays.asList(1,3),"PNG",640,90,()->true));assertEquals(before,ledger.list().size());
        JSONObject jpeg=RenderedConversions.pdfPages(context,ledger,source.getString("id"),Collections.singletonList(1),"JPEG",640,90,()->true).get(0);Bitmap image=BitmapFactory.decodeFile(ledger.verifiedFile(jpeg.getString("id")).getPath());assertRed(image.getPixel(320,320));image.recycle();
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){JSONObject ui=throughRenderMenu(scene,ledger,source,"PNG");assertTrue(ui.getString("name").endsWith("-p1.png"));screenshot("android-pdf-page-assets.png");}
        assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());assertArrayEquals(bytes.toByteArray(),Files.readAllBytes(ledger.verifiedFile(source.getString("id")).toPath()));rendererExits();
    }
    @Test public void rendererFailureKeepsOriginalCleansTaskAndAllowsRetry()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);JSONObject source=ledger.importCopy(new ByteArrayInputStream(new byte[]{(byte)0xff}),"invalid.html","text/html","import",null);
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
            AtomicBoolean ready=new AtomicBoolean();until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);ready.set(list.getAdapter()!=null&&list.getAdapter().getCount()==1);});return ready.get();});
            for(int attempt=0;attempt<2;attempt++){
                scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);assertTrue(list.performItemClick(list.getChildAt(0),0,list.getAdapter().getItemId(0)));});tapNative("转换格式");tapNative("开始转换");
                AtomicBoolean error=new AtomicBoolean();until(90000,()->{scene.onActivity(a->error.set(containsText(a.getWindow().getDecorView(),"不是有效的 UTF-8")));return error.get();});assertEquals(1,ledger.list().size());
            }
            screenshot("android-render-error-retry.png");
        }
        File tasks=new File(context.getCacheDir(),"asset-render-tasks");assertNotNull(tasks.list());assertEquals(0,tasks.list().length);ledger.verifiedFile(source.getString("id"));rendererExits();
    }
    @Test public void publicBrowserInputsCarryChooserMarkerActualFilesAndNativeText()throws Exception{
        try(ActivityScenario<UploadProbeActivity> scene=ActivityScenario.launch(new Intent(context,UploadProbeActivity.class))){
            AtomicBoolean loaded=new AtomicBoolean();until(()->{scene.onActivity(a->loaded.set(a.web.getProgress()==100));return loaded.get();});
            AtomicReference<String> rectangle=new AtomicReference<>();scene.onActivity(a->a.web.evaluateJavascript("(function(){var i=document.querySelector('#upload');i.accept='application/octet-stream,"+a.marker+"';var r=i.getBoundingClientRect();return JSON.stringify({x:r.left+20,y:r.top+20})})()",rectangle::set));until(()->rectangle.get()!=null);
            JSONObject r=new JSONObject(String.valueOf(new JSONTokener(rectangle.get()).nextValue()));scene.onActivity(a->{try{WebInputs.tap(a.web,r.optDouble("x"),r.optDouble("y"));}catch(Exception e){throw new RuntimeException(e);}});
            AtomicInteger accepted=new AtomicInteger();until(()->{scene.onActivity(a->accepted.set(a.accepted));return accepted.get()==1;});
            AtomicReference<String> files=new AtomicReference<>();until(()->{scene.onActivity(a->a.web.evaluateJavascript("window.uploaded",files::set));return files.get()!=null&&!files.get().equals("null");});
            String uploaded=String.valueOf(new JSONTokener(files.get()).nextValue());assertTrue("Browser file read failed: "+uploaded,uploaded.startsWith("["));JSONArray actual=new JSONArray(uploaded);assertEquals(2,actual.length());
            for(int i=0;i<2;i++){String type=i==0?"html":"image";byte[] bytes;try(InputStream input=context.getContentResolver().openInputStream(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/"+type))){ByteArrayOutputStream out=new ByteArrayOutputStream();byte[] buffer=new byte[4096];int n;while((n=input.read(buffer))!=-1)out.write(buffer,0,n);bytes=out.toByteArray();}StringBuilder hash=new StringBuilder();for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(bytes))hash.append(String.format(Locale.ROOT,"%02x",b&255));assertEquals(bytes.length,actual.getJSONObject(i).getInt("size"));assertEquals(hash.toString(),actual.getJSONObject(i).getString("sha"));}
            AtomicBoolean focused=new AtomicBoolean();scene.onActivity(a->a.web.evaluateJavascript("document.querySelector('#prompt-textarea').focus();true",value->focused.set(true)));until(focused::get);
            AtomicBoolean inserted=new AtomicBoolean();scene.onActivity(a->inserted.set(WebInputs.insert(a.web,"离线任务输入验证")));assertTrue("Native input connection unavailable",inserted.get());
            AtomicReference<String> text=new AtomicReference<>();until(()->{scene.onActivity(a->a.web.evaluateJavascript("document.querySelector('#prompt-textarea').value",text::set));return text.get()!=null&&text.get().contains("离线任务输入验证");});
            scene.onActivity(a->{try{WebInputs.tap(a.web,25,180);}catch(Exception e){throw new RuntimeException(e);}});AtomicInteger rejected=new AtomicInteger();until(()->{scene.onActivity(a->{rejected.set(a.rejected);accepted.set(a.accepted);});return rejected.get()==1;});assertEquals(1,accepted.get());
            screenshot("android-offline-upload-probe.png");
        }
    }
    @Test public void assetDialogHandsActualFilesToTargetWebpageAndSendsOnce()throws Exception{
        AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);List<JSONObject> originals=new ArrayList<>();
        for(String kind:new String[]{"html","image"})try(InputStream input=context.getContentResolver().openInputStream(Uri.parse("content://"+FixtureFilesProvider.AUTHORITY+"/"+kind))){originals.add(ledger.importCopy(input,kind.equals("html")?"offline-report.html":"offline-image.png",kind.equals("html")?"text/html":"image/png","import",null));}
        MainActivity.handoffFixture=(owner,request)->{
            String html="<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'><style>body{font:16px sans-serif;padding:16px;background:white;color:#171717}textarea{display:block;width:90%;height:140px}button{padding:12px}input[type=file]{display:none}</style><h2>离线附件流程验收</h2><p>测试页面，不调用 ChatGPT 服务</p><form><input type=file multiple accept='*/*'><div id=files></div><textarea id=prompt-textarea></textarea><button type=button data-testid=send-button disabled>发送</button></form><div id=messages></div><script>"+
                "window.fixtureOwner="+JSONObject.quote(owner)+";window.sentCount=0;window.receivedFiles=[];var input=document.querySelector('input'),text=document.querySelector('textarea'),send=document.querySelector('button'),box=document.querySelector('#files');function update(){send.disabled=!text.value||!window.receivedFiles.length;}text.addEventListener('input',update);input.onchange=async function(){box.innerHTML='<div role=progressbar>读取附件</div>';window.receivedFiles=[];for(var f of input.files){var bytes=await f.arrayBuffer(),hash=await crypto.subtle.digest('SHA-256',bytes);window.receivedFiles.push({name:f.name,size:f.size,sha:Array.from(new Uint8Array(hash)).map(x=>x.toString(16).padStart(2,'0')).join('')});}box.innerHTML='';for(var file of window.receivedFiles){var row=document.createElement('div');row.setAttribute('data-testid','attachment');row.setAttribute('data-attachment-name',file.name);row.textContent=file.name;var remove=document.createElement('button');remove.type='button';remove.setAttribute('data-testid','remove-file');remove.textContent='移除';row.appendChild(remove);box.appendChild(row);}update();};send.onclick=function(){if(send.disabled)return;window.sentCount++;var message=document.createElement('div');message.setAttribute('data-message-author-role','user');message.textContent=text.value;document.querySelector('#messages').appendChild(message);text.value='';update();history.pushState({},'', '/c/offline-fixture');};</script>";
            return new android.webkit.WebResourceResponse("text/html","UTF-8",new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        };
        android.app.Instrumentation.ActivityMonitor monitor=InstrumentationRegistry.getInstrumentation().addMonitor(MainActivity.class.getName(),null,false);MainActivity main=null;
        Set<String> before=new HashSet<>();HandoffRuntime runtime=HandoffRuntime.get(context);for(JSONObject job:runtime.store.list(account))before.add(job.getString("id"));
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
            AtomicBoolean ready=new AtomicBoolean();until(()->{scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);ready.set(list.getAdapter()!=null&&list.getAdapter().getCount()==2);});return ready.get();});
            tapNative("交给 GPT");tapNative("选择附件（0）");selectNativeFile("offline-report.html · "+android.text.format.Formatter.formatShortFileSize(context,originals.get(0).getLong("size")));selectNativeFile("offline-image.png · "+android.text.format.Formatter.formatShortFileSize(context,originals.get(1).getLong("size")));tapNative("确定");
            until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText("选择附件（2）"))if("选择附件（2）".contentEquals(node.getText()==null?"":node.getText()))return true;return false;});
            chooseFormat("另一个测试账号 · fixture@example.test");chooseSpinner(1,"HTML 结构解读");chooseSpinner(2,"前端工程师");screenshot("android-handoff-review.png");
            // A different account requires an explicit native checkbox. First try must stay here.
            tapNative("新建对话并发送");SystemClock.sleep(300);assertNull(monitor.getLastActivity());
            tapNative("我确认将所选文件发送到另一个账号");
            // Supply instructions through the real dialog edit field, retaining the chosen files.
            // Keep both the selected Skill and explicit instructions in the sent prompt.
            until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;return setInstruction(root);});
            tapNative("新建对话并发送");main=(MainActivity)InstrumentationRegistry.getInstrumentation().waitForMonitorWithTimeout(monitor,30000);assertNotNull("Target MainActivity was not opened",main);
            AtomicReference<JSONObject> result=new AtomicReference<>();until(45000,()->{for(JSONObject job:runtime.store.list(account))if(!before.contains(job.getString("id"))){result.set(job);return !HandoffStore.active(job.optString("status"));}return false;});JSONObject job=result.get();assertNotNull(job);assertEquals(job.toString(),"submitted",job.getString("status"));assertEquals(other,job.getString("targetAccountId"));assertEquals(account,job.getString("sourceAccountId"));
            MainActivity target=main;AtomicReference<String> page=new AtomicReference<>();InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{WebView web=target.recoveryCurrentWeb();assertNotNull(web);assertFalse(web.getSettings().getAllowContentAccess());web.evaluateJavascript("JSON.stringify({owner:window.fixtureOwner,count:window.sentCount,files:window.receivedFiles,prompt:document.querySelector('[data-message-author-role=user]').textContent})",page::set);});until(()->page.get()!=null);JSONObject observed=new JSONObject(String.valueOf(new JSONTokener(page.get()).nextValue()));assertEquals(other,observed.getString("owner"));assertEquals(1,observed.getInt("count"));JSONArray uploaded=observed.getJSONArray("files");assertEquals(2,uploaded.length());
            for(int i=0;i<2;i++){assertEquals(originals.get(i).getLong("size"),uploaded.getJSONObject(i).getLong("size"));assertEquals(originals.get(i).getString("sha256"),uploaded.getJSONObject(i).getString("sha"));assertEquals(originals.get(i).getString("sha256"),ledger.get(originals.get(i).getString("id")).getString("sha256"));}
            assertTrue(uploaded.getJSONObject(0).getString("name").endsWith(".txt"));assertEquals(0,new AssetLedger(context.getFilesDir(),other).list().size());
            until(()->!new File(new File(new File(context.getFilesDir(),"handoff"),"staging"),job.getString("id")).exists());
            JSONObject payload=runtime.store.payload(job.getString("id"));assertEquals("skill-001",payload.getJSONObject("request").getString("skillId"));assertEquals("studio-agent-004",payload.getJSONObject("request").getString("agentId"));assertEquals(payload.getString("prompt"),observed.getString("prompt"));assertTrue(observed.getString("prompt").contains("HTML 结构解读"));assertTrue(observed.getString("prompt").contains(SkillCatalog.packaged(context.getAssets()).agent("studio-agent-004").getString("instructions")));JSONObject file=job.getJSONArray("files").getJSONObject(0);Uri revoked=new Uri.Builder().scheme("content").authority(context.getPackageName()+".handoff").appendPath(job.getString("id")).appendPath(payload.getString("uploadToken")).appendPath(file.getString("stageId")).build();
            try{context.getContentResolver().openInputStream(revoked);fail("Finished task still exposes file bytes");}catch(FileNotFoundException expected){}
            try{runtime.store.claim(job.getString("id"),payload.getString("launchToken"));fail("Completed task replayed");}catch(Exception expected){}
            screenshot("android-handoff-submitted.png");
        }finally{if(main!=null){MainActivity target=main;InstrumentationRegistry.getInstrumentation().runOnMainSync(target::finish);}MainActivity.handoffFixture=null;InstrumentationRegistry.getInstrumentation().removeMonitor(monitor);}
    }
    private boolean setInstruction(android.view.accessibility.AccessibilityNodeInfo node){
        if("android.widget.EditText".equals(String.valueOf(node.getClassName()))&&String.valueOf(node.getHintText()).contains("说明希望")){android.os.Bundle value=new android.os.Bundle();value.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,"请检查这些离线附件。不要访问外部服务。");return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,value);}
        for(int i=0;i<node.getChildCount();i++){android.view.accessibility.AccessibilityNodeInfo child=node.getChild(i);if(child!=null&&setInstruction(child))return true;}return false;
    }
    @Test public void originalRoleAloneUsesNoDefaultSkillAndSubmitsExactlyOnce()throws Exception{
        HandoffRuntime runtime=HandoffRuntime.get(context);Set<String> before=new HashSet<>();for(JSONObject job:runtime.store.list(account))before.add(job.getString("id"));
        MainActivity.handoffFixture=(id,request)->new android.webkit.WebResourceResponse("text/html","UTF-8",new ByteArrayInputStream(("<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'><p>Role task fixture, not ChatGPT</p><textarea id='prompt-textarea' style='width:95%;height:160px'></textarea><button type='button' data-testid='send-button' disabled>发送</button><div id='messages'></div><script>window.sentCount=0;var e=document.querySelector('textarea'),b=document.querySelector('button');e.addEventListener('input',function(){b.disabled=!e.value});b.onclick=function(){if(b.disabled)return;window.sentCount++;var m=document.createElement('div');m.dataset.messageAuthorRole='user';m.textContent=e.value;document.querySelector('#messages').appendChild(m);e.value='';b.disabled=true;history.pushState({},'', '/c/role-fixture');};</script>").getBytes(StandardCharsets.UTF_8)));
        android.app.Instrumentation.ActivityMonitor monitor=InstrumentationRegistry.getInstrumentation().addMonitor(MainActivity.class.getName(),null,false);MainActivity main=null;
        try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class).putExtra("skills",true))){
            until(()->{AtomicInteger count=new AtomicInteger();scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);count.set(list.getAdapter()==null?0:list.getAdapter().getCount());});return count.get()==121;});
            tapNative("智能体 32");tapNative("互联网产品经理");tapNative("交给 GPT");tapNative("新建对话并发送");main=(MainActivity)InstrumentationRegistry.getInstrumentation().waitForMonitorWithTimeout(monitor,30000);assertNotNull(main);
            AtomicReference<JSONObject> result=new AtomicReference<>();until(45000,()->{for(JSONObject job:runtime.store.list(account))if(!before.contains(job.getString("id"))){result.set(job);return !HandoffStore.active(job.optString("status"));}return false;});JSONObject job=result.get();assertEquals(job.toString(),"submitted",job.getString("status"));JSONObject payload=runtime.store.payload(job.getString("id")),request=payload.getJSONObject("request");assertEquals("studio-agent-001",request.getString("agentId"));assertEquals("",request.getString("skillId"));assertEquals(0,request.getJSONArray("assetIds").length());
            MainActivity target=main;AtomicReference<String> value=new AtomicReference<>();InstrumentationRegistry.getInstrumentation().runOnMainSync(()->target.recoveryCurrentWeb().evaluateJavascript("JSON.stringify({count:window.sentCount,prompt:document.querySelector('[data-message-author-role=user]').textContent})",value::set));until(()->value.get()!=null);JSONObject observed=new JSONObject(String.valueOf(new JSONTokener(value.get()).nextValue()));assertEquals(1,observed.getInt("count"));assertTrue(observed.getString("prompt").contains(SkillCatalog.packaged(context.getAssets()).agent("studio-agent-001").getString("instructions")));assertEquals(payload.getString("prompt"),observed.getString("prompt"));assertThrows(Exception.class,()->runtime.store.claim(job.getString("id"),payload.getString("launchToken")));screenshot("android-role-only-submitted.png");
        }finally{if(main!=null){MainActivity target=main;InstrumentationRegistry.getInstrumentation().runOnMainSync(target::finish);}MainActivity.handoffFixture=null;InstrumentationRegistry.getInstrumentation().removeMonitor(monitor);}
    }
    private View description(View root,String prefix){
        if(root.getContentDescription()!=null&&root.getContentDescription().toString().startsWith(prefix))return root;
        if(root instanceof ViewGroup)for(int i=0;i<((ViewGroup)root).getChildCount();i++){View found=description(((ViewGroup)root).getChildAt(i),prefix);if(found!=null)return found;}return null;
    }
    @Test public void publicProfileLanguageCapabilitiesAreMeasuredAcrossFramesAndWorkers()throws Exception{
        try(ActivityScenario<EnvironmentProbeActivity> scene=ActivityScenario.launch(new Intent(context,EnvironmentProbeActivity.class))){
            JSONObject evidence=new JSONObject().put("scope","Offline public API probe; no account data or real ChatGPT").put("androidApi",android.os.Build.VERSION.SDK_INT);
            android.content.pm.PackageInfo engine=androidx.webkit.WebViewCompat.getCurrentWebViewPackage(context);evidence.put("webViewPackage",engine==null?"unknown":engine.packageName).put("webViewVersion",engine==null?"unknown":engine.versionName);
            JSONArray profiles=new JSONArray();
            for(int i=0;i<2;i++){
                final int slot=i;AtomicReference<JSONObject> result=new AtomicReference<>();
                until(25000,()->{scene.onActivity(a->a.pages[slot].evaluateJavascript("JSON.stringify(window.result||{})",raw->{try{result.set(new JSONObject(String.valueOf(new JSONTokener(raw).nextValue())));}catch(Exception ignored){}}));JSONObject r=result.get();return r!=null&&r.has("main")&&r.has("frame")&&(r.has("worker")||r.has("workerError"));});
                JSONObject profile=result.get();scene.onActivity(a->{try{profile.put("requestedContextLanguage",a.languages[slot]).put("requestedTimeZoneNotApplied",a.zones[slot]).put("customHeaderFeature",a.customHeaders).put("headerError",a.errors.getOrDefault(a.languages[slot],""));JSONObject requests=new JSONObject();for(Map.Entry<String,String> e:a.headers.entrySet())if(e.getKey().startsWith(a.languages[slot]+" "))requests.put(e.getKey().substring(a.languages[slot].length()+1),e.getValue());profile.put("acceptLanguageByRequest",requests);}catch(JSONException e){throw new RuntimeException(e);}});profiles.put(profile);
            }
            evidence.put("profiles",profiles);encodedEvidence("android-language-capabilities.json","application/json",new ByteArrayInputStream(evidence.toString(2).getBytes(StandardCharsets.UTF_8)));screenshot("android-language-api-probe.png");
            for(int i=0;i<profiles.length();i++){JSONObject p=profiles.getJSONObject(i);assertTrue(p.toString(),p.getString("headerError").isEmpty());if(p.getBoolean("customHeaderFeature")){String desired=p.getString("requestedContextLanguage"),actual=p.getJSONObject("acceptLanguageByRequest").getString("https://language-probe.example.test/main");assertTrue("Custom header did not lead with requested language: "+p,actual.startsWith(desired));}}
        }
    }
    private void nativeAccountPicker(ActivityScenario<MainActivity> scene){scene.onActivity(a->{View account=description(a.getWindow().getDecorView(),"切换账号，当前：");assertNotNull(account);assertTrue(account.performClick());});}
    private void nativeMenu(ActivityScenario<MainActivity> scene){scene.onActivity(a->{View menu=description(a.getWindow().getDecorView(),"更多功能");assertNotNull(menu);assertTrue(menu.performClick());});}
    private void tapContaining(String text)throws Exception{until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();if(root==null)return false;for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(text)){if(node.getText()!=null&&node.getText().toString().contains(text)){tapNode(node);return true;}}return false;});}
    private String pageValue(ActivityScenario<MainActivity> scene,String script)throws Exception{
        AtomicReference<String> value=new AtomicReference<>();
        AtomicBoolean issued=new AtomicBoolean();
        until(()->{
            scene.onActivity(a->{
                WebView web=a.recoveryCurrentWeb();
                if(web==null||!issued.compareAndSet(false,true))return;
                assertNotNull(web);
                web.evaluateJavascript(script,value::set);
            });
            return value.get()!=null;
        });return String.valueOf(new JSONTokener(value.get()).nextValue());
    }
    private JSONObject recoveryPage(ActivityScenario<MainActivity> scene)throws Exception{return new JSONObject(pageValue(scene,"JSON.stringify((function(){var e=document.querySelector('#prompt-textarea'),s=document.querySelector('#reading');return {ready:!!e,draft:e?(e.tagName==='TEXTAREA'?e.value:e.innerText):'',scroll:s?s.scrollTop:0,owner:window.fixtureOwner,mark:window.fixtureMark||'',sent:window.sentCount||0};})())"));}
    private void recoveryWorkspace()throws Exception{WorkspaceState state=WorkspaceFiles.read(context.getFilesDir());state.activeAccount=account;state.find(account).current().url="https://chatgpt.com/c/recovery-fixture";new StateStore(context.getFilesDir()).save(state);}
    private void recoveryFixture(AtomicReference<String> prefill,AtomicBoolean editable,AtomicBoolean sent,AtomicInteger loads){
        MainActivity.handoffFixture=(owner,request)->{
            if(request.isForMainFrame())loads.incrementAndGet();StringBuilder body=new StringBuilder();for(int i=0;i<24;i++)body.append("<section data-message-id='fixture-message-").append(i).append("' style='height:160px;border-bottom:1px solid #ddd'>离线阅读素材 ").append(i).append("</section>");
            if(sent.get())body.append("<p data-message-author-role='user' id='already-sent'></p>");
            String html="<!doctype html><html><head><title>离线页面恢复验收</title><meta name='viewport' content='width=device-width,initial-scale=1'><style>body{margin:12px;font:16px sans-serif;color:#171717;background:white}#reading{height:56vh;overflow:auto;border:1px solid #ddd}#prompt-textarea{display:block;box-sizing:border-box;width:100%;height:90px;border:1px solid #aaa}p{margin:10px 0}</style></head><body><p>离线恢复测试，不调用 ChatGPT 服务</p><div id='reading'>"+body+"</div>"+(editable.get()?"<div id='prompt-textarea' contenteditable='true'></div>":"<textarea id='prompt-textarea'></textarea>")+"<button type='button' id='send'>离线发送计数</button><script>window.fixtureOwner="+JSONObject.quote(owner)+";window.sentCount=0;window.fixtureMark='';var e=document.querySelector('#prompt-textarea'),prefill="+JSONObject.quote(prefill.get())+";if(e.tagName==='TEXTAREA')e.value=prefill;else e.textContent=prefill;var previous=document.querySelector('#already-sent');if(previous)previous.textContent="+JSONObject.quote("网页已有不同草稿")+";document.querySelector('#send').onclick=function(){window.sentCount++;};</script></body></html>";
            return new android.webkit.WebResourceResponse("text/html","UTF-8",new ByteArrayInputStream(html.getBytes(StandardCharsets.UTF_8)));
        };
    }
    @Test public void draftsAndReadingRestoreAcrossRecreationAndPreserveConflicts()throws Exception{
        recoveryWorkspace();WorkspaceState.Account owner=WorkspaceFiles.read(context.getFilesDir()).find(account);String tab=owner.activeTab,url=owner.current().url;
        PageRecoveryStore records=new PageRecoveryStore(context.getFilesDir(),DevicePayloadKeys.recoveryCipher(context));AtomicReference<String> prefill=new AtomicReference<>("");AtomicBoolean editable=new AtomicBoolean(),sent=new AtomicBoolean();AtomicInteger loads=new AtomicInteger();recoveryFixture(prefill,editable,sent,loads);
        try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
            until(()->recoveryPage(scene).optBoolean("ready"));pageValue(scene,"(function(){var e=document.querySelector('#prompt-textarea');e.value='恢复前的草稿';e.dispatchEvent(new Event('input',{bubbles:true}));document.querySelector('#reading').scrollTop=1400;return 'set';})()");
            until(()->{JSONObject r=records.load(account,owner.storageId,tab,url);return r!=null&&r.optString("draft").equals("恢复前的草稿")&&Math.abs(r.optDouble("scroll")-1400)<8;});
            scene.onActivity(a->BrowserMemory.get(a).clear());scene.recreate();until(()->{JSONObject p=recoveryPage(scene);return p.optString("draft").equals("恢复前的草稿")&&Math.abs(p.optDouble("scroll")-1400)<8;});assertEquals(0,recoveryPage(scene).getInt("sent"));screenshot("android-recovery-restored.png");
            prefill.set("网页已有不同草稿");scene.onActivity(a->BrowserMemory.get(a).clear());scene.recreate();until(()->recoveryPage(scene).optString("draft").equals("网页已有不同草稿"));
            until(()->{JSONObject r=records.load(account,owner.storageId,tab,url);return r!=null&&r.optString("draft").equals("网页已有不同草稿")&&r.optString("alternativeDraft").equals("恢复前的草稿");});
            screenshot("android-recovery-conflict.png");nativeMenu(scene);tapNative("账号管理");tapNative("本机草稿");tapNative("关闭");
            editable.set(true);prefill.set("");scene.onActivity(a->BrowserMemory.get(a).clear());scene.recreate();until(()->recoveryPage(scene).optString("draft").equals("网页已有不同草稿"));assertEquals(0,recoveryPage(scene).getInt("sent"));screenshot("android-recovery-editable.png");
            sent.set(true);scene.onActivity(a->BrowserMemory.get(a).clear());scene.recreate();until(()->recoveryPage(scene).optBoolean("ready"));until(()->{JSONObject r=records.load(account,owner.storageId,tab,url);return r!=null&&r.optString("draft").isEmpty();});assertEquals("",recoveryPage(scene).getString("draft"));assertEquals(0,recoveryPage(scene).getInt("sent"));
        }finally{MainActivity.handoffFixture=null;}
    }
    @Test public void encryptedSnapshotIsReadOnlyAccountScopedAndReconnectsWithoutSending()throws Exception{
        recoveryWorkspace();WorkspaceState.Account owner=WorkspaceFiles.read(context.getFilesDir()).find(account);String tab=owner.activeTab,url=owner.current().url;
        PageRecoveryStore records=new PageRecoveryStore(context.getFilesDir(),DevicePayloadKeys.recoveryCipher(context));AtomicInteger loads=new AtomicInteger();AtomicBoolean offline=new AtomicBoolean(false);
        recoveryFixture(new AtomicReference<>(""),new AtomicBoolean(),new AtomicBoolean(),loads);MainActivity.HandoffFixture live=MainActivity.handoffFixture;
        MainActivity.handoffFixture=(id,request)->{if(offline.get()&&account.equals(id)&&request.isForMainFrame())return new android.webkit.WebResourceResponse("text/html","UTF-8",503,"Service Unavailable",new HashMap<>(),new ByteArrayInputStream("offline".getBytes(StandardCharsets.UTF_8)));return live.response(id,request);};
        try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
            until(()->recoveryPage(scene).optBoolean("ready"));pageValue(scene,"(function(){document.querySelector('[data-message-id=fixture-message-8]').textContent='离线对话标记';var e=document.querySelector('#prompt-textarea');e.value='离线前未发送草稿';e.dispatchEvent(new Event('input',{bubbles:true}));document.querySelector('#reading').scrollTop=1400;return 'set';})()");
            until(50000,()->{JSONObject r=records.load(account,owner.storageId,tab,url),p=r==null?null:r.optJSONObject("page");return p!=null&&p.has("image")&&p.getJSONArray("messages").getJSONObject(8).getString("text").equals("离线对话标记")&&r.optString("draft").equals("离线前未发送草稿");});
            File encrypted=new File(context.getFilesDir(),"page-recovery/"+account+"/"+owner.storageId+"/"+tab+".bin");byte[] before=Files.readAllBytes(encrypted.toPath());assertFalse(new String(before,StandardCharsets.UTF_8).contains("离线对话标记"));
            pageValue(scene,"(function(){var e=document.createElement('input');e.type='password';e.id='fixture-password';e.value='not-a-real-password';document.body.appendChild(e);return 'shown';})()");SystemClock.sleep(5000);assertArrayEquals("Visible password fields must prevent a new checkpoint",before,Files.readAllBytes(encrypted.toPath()));pageValue(scene,"document.getElementById('fixture-password').remove();'removed'");
            offline.set(true);scene.onActivity(a->BrowserMemory.get(a).clear());scene.recreate();
            until(()->{AtomicBoolean shown=new AtomicBoolean();scene.onActivity(a->{View snapshot=a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot");shown.set(snapshot!=null&&snapshot.isShown()&&!a.recoveryCurrentWeb().isEnabled());});return shown.get();});
            scene.moveToState(androidx.lifecycle.Lifecycle.State.STARTED);scene.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED);until(()->{AtomicBoolean shown=new AtomicBoolean();scene.onActivity(a->shown.set(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")!=null));return shown.get();});
            tapNative("查看画面");until(()->{AtomicBoolean found=new AtomicBoolean();scene.onActivity(a->found.set(description(a.getWindow().getDecorView(),"上次保存的页面画面，只读")!=null));return found.get();});screenshot("android-offline-picture.png");tapNative("查看文字");
            until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();return root!=null&&!root.findAccessibilityNodeInfosByText("离线对话标记").isEmpty();});screenshot("android-offline-text.png");
            nativeAccountPicker(scene);tapContaining("另一个测试账号");until(()->recoveryPage(scene).optString("owner").equals(other));scene.onActivity(a->assertNull(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")));
            nativeAccountPicker(scene);tapContaining("本地验收账号");until(()->{AtomicBoolean shown=new AtomicBoolean();scene.onActivity(a->shown.set(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")!=null));return shown.get();});
            offline.set(false);tapNative("重新连接");until(()->{JSONObject p=recoveryPage(scene);AtomicBoolean hidden=new AtomicBoolean();scene.onActivity(a->hidden.set(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")==null));return hidden.get()&&p.optString("draft").equals("离线前未发送草稿")&&Math.abs(p.optDouble("scroll")-1400)<8;});assertEquals(0,recoveryPage(scene).getInt("sent"));
        }finally{MainActivity.handoffFixture=null;}
    }
    @Test public void sameTabNavigationDoesNotAttachAnOldConversationSnapshotToANewUrl()throws Exception{
        recoveryWorkspace();WorkspaceState.Account owner=WorkspaceFiles.read(context.getFilesDir()).find(account);String tab=owner.activeTab,oldURL=owner.current().url,newURL="https://chatgpt.com/c/other-fixture";PageRecoveryStore records=new PageRecoveryStore(context.getFilesDir(),DevicePayloadKeys.recoveryCipher(context));
        recoveryFixture(new AtomicReference<>(""),new AtomicBoolean(),new AtomicBoolean(),new AtomicInteger());
        try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
            until(()->recoveryPage(scene).optBoolean("ready"));pageValue(scene,"(function(){document.querySelector('[data-message-id=fixture-message-0]').textContent='旧对话内容';return 'set';})()");
            until(()->{JSONObject r=records.load(account,owner.storageId,tab,oldURL);return r!=null&&r.has("page")&&r.getJSONObject("page").getJSONArray("messages").getJSONObject(0).getString("text").equals("旧对话内容");});
            pageValue(scene,"(function(){history.pushState({},'', '/c/other-fixture');document.querySelectorAll('[data-message-id],[data-message-author-role]').forEach(function(n){n.remove()});var e=document.querySelector('#prompt-textarea');e.value='新对话草稿';e.dispatchEvent(new Event('input',{bubbles:true}));return 'moved';})()");
            until(()->{JSONObject r=records.load(account,owner.storageId,tab,newURL);return r!=null&&r.optString("draft").equals("新对话草稿");});JSONObject saved=records.load(account,owner.storageId,tab,newURL);assertFalse("A previous conversation was attached to the new URL",saved.has("page"));assertEquals(0,recoveryPage(scene).getInt("sent"));
        }finally{MainActivity.handoffFixture=null;}
    }
    @Test public void authenticationFailureRevealsTheLivePageWithoutRestoringDraftIntoIt()throws Exception{
        recoveryWorkspace();WorkspaceState.Account owner=WorkspaceFiles.read(context.getFilesDir()).find(account);String tab=owner.activeTab,url=owner.current().url;PageRecoveryStore records=new PageRecoveryStore(context.getFilesDir(),DevicePayloadKeys.recoveryCipher(context));
        JSONObject page=new JSONObject().put("title","Prior conversation").put("capturedAt",1).put("truncated",false).put("messages",new JSONArray().put(new JSONObject().put("role","user").put("text","已保存的旧消息")));
        JSONObject saved=new JSONObject().put("schema",1).put("accountId",account).put("storageId",owner.storageId).put("tabId",tab).put("url",url).put("draft","不应写入登录页的草稿").put("scroll",0).put("ratio",0).put("capturedAt",1).put("page",page);records.save(saved,records.generation(account,owner.storageId));
        MainActivity.handoffFixture=(id,request)->new android.webkit.WebResourceResponse("text/html","UTF-8",403,"Forbidden",new HashMap<>(),new ByteArrayInputStream("<!doctype html><input type=password value='test-only'><textarea id=prompt-textarea></textarea><article data-message-id=misleading>challenge</article>".getBytes(StandardCharsets.UTF_8)));
        try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
            until(()->{AtomicBoolean visible=new AtomicBoolean();scene.onActivity(a->{WebView web=a.recoveryCurrentWeb();visible.set(web!=null&&a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")==null&&web.isEnabled());});return visible.get()&&"true".equals(pageValue(scene,"String(!!document.querySelector('input[type=password]'))"));});
            SystemClock.sleep(4500);assertEquals("",pageValue(scene,"document.querySelector('#prompt-textarea').value"));JSONObject retained=records.load(account,owner.storageId,tab,url);assertEquals("不应写入登录页的草稿",retained.getString("draft"));assertEquals("已保存的旧消息",retained.getJSONObject("page").getJSONArray("messages").getJSONObject(0).getString("text"));
        }finally{MainActivity.handoffFixture=null;}
    }
    @Test public void windowRecreationAndNativeTabCardsKeepVisitedPagesAndCustomTitles()throws Exception{
        recoveryWorkspace();AtomicInteger loads=new AtomicInteger();recoveryFixture(new AtomicReference<>(""),new AtomicBoolean(),new AtomicBoolean(),loads);
        try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
            until(()->recoveryPage(scene).optBoolean("ready"));AtomicReference<WebView> original=new AtomicReference<>();scene.onActivity(a->original.set(a.recoveryCurrentWeb()));String mark=WorkspaceState.id();pageValue(scene,"(function(){window.fixtureMark="+JSONObject.quote(mark)+";document.querySelector('#prompt-textarea').value='窗口重建保留的草稿';document.querySelector('#reading').scrollTop=1100;return 'set';})()");
            nativeAccountPicker(scene);tapContaining("另一个测试账号");until(()->recoveryPage(scene).optString("owner").equals(other));
            AtomicReference<String> inactiveVisibility=new AtomicReference<>();until(()->{scene.onActivity(a->{assertEquals(View.VISIBLE,original.get().getVisibility());assertEquals(0f,original.get().getAlpha(),0f);assertFalse(original.get().isEnabled());assertEquals(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS,original.get().getImportantForAccessibility());original.get().evaluateJavascript("document.visibilityState",inactiveVisibility::set);});return "\"visible\"".equals(inactiveVisibility.get());});
            nativeAccountPicker(scene);tapContaining("本地验收账号");until(()->recoveryPage(scene).optString("owner").equals(account));assertEquals(2,loads.get());
            scene.recreate();scene.onActivity(a->assertSame(original.get(),a.recoveryCurrentWeb()));assertEquals(mark,recoveryPage(scene).getString("mark"));assertEquals("窗口重建保留的草稿",recoveryPage(scene).getString("draft"));assertEquals(2,loads.get());
            scene.onActivity(a->{View tabs=description(a.getWindow().getDecorView(),"查看标签页：");assertNotNull(tabs);assertTrue(tabs.performClick());});
            tapNative("全部账号");scene.onActivity(a->{assertEquals(1f,a.recoveryCurrentWeb().getAlpha(),0f);assertFalse(a.recoveryCurrentWeb().isEnabled());android.widget.ListView grid=find(a.getWindow().getDecorView(),android.widget.ListView.class);assertNotNull(grid);assertEquals(2,grid.getAdapter().getCount());find(a.getWindow().getDecorView(),EditText.class).setText("不应存在的标签");assertEquals(0,grid.getAdapter().getCount());find(a.getWindow().getDecorView(),EditText.class).setText("");});
            until(()->{AtomicBoolean found=new AtomicBoolean();scene.onActivity(a->{View menu=description(a.getWindow().getDecorView(),"管理标签页：");if(menu!=null){found.set(menu.performClick());}});return found.get();});tapNative("重命名");
            until(()->{android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();return root!=null&&setAccessibleText(root,"标签名称","窗口保活命名");});tapNative("保存");
            scene.onActivity(a->find(a.getWindow().getDecorView(),EditText.class).setText("窗口保活命名"));scene.recreate();
            scene.onActivity(a->{assertSame(original.get(),a.recoveryCurrentWeb());assertEquals("窗口保活命名",find(a.getWindow().getDecorView(),EditText.class).getText().toString());assertEquals(1,find(a.getWindow().getDecorView(),android.widget.ListView.class).getAdapter().getCount());});
            WorkspaceState saved=WorkspaceFiles.read(context.getFilesDir());assertTrue(saved.find(account).current().customTitle);assertEquals("窗口保活命名",saved.find(account).current().title);assertEquals(2,loads.get());scene.onActivity(a->find(a.getWindow().getDecorView(),EditText.class).setText(""));screenshot("android-tabs-native-overview.png");tapNative("关闭");assertEquals(mark,recoveryPage(scene).getString("mark"));screenshot("android-browser-native-shell.png");
        }finally{MainActivity.handoffFixture=null;}
    }
    private boolean setAccessibleText(android.view.accessibility.AccessibilityNodeInfo node,String label,String text){
        if("android.widget.EditText".equals(String.valueOf(node.getClassName()))&&label.contentEquals(node.getContentDescription()==null?"":node.getContentDescription())){android.os.Bundle value=new android.os.Bundle();value.putCharSequence(android.view.accessibility.AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,text);return node.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_SET_TEXT,value);}
        for(int i=0;i<node.getChildCount();i++){android.view.accessibility.AccessibilityNodeInfo child=node.getChild(i);if(child!=null&&setAccessibleText(child,label,text))return true;}return false;
    }
    @Test public void switchingAccountsAndUndoCloseReuseTheLivePage()throws Exception{
        assertFalse("Foreground page reuse must not depend on a background service",KeepaliveService.enabled(context));assertFalse(KeepaliveService.running());
        recoveryWorkspace();AtomicReference<String> prefill=new AtomicReference<>("");AtomicInteger loads=new AtomicInteger();recoveryFixture(prefill,new AtomicBoolean(),new AtomicBoolean(),loads);
        try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
            until(()->recoveryPage(scene).optBoolean("ready"));AtomicReference<WebView> originalWeb=new AtomicReference<>();scene.onActivity(a->originalWeb.set(a.recoveryCurrentWeb()));String marker=WorkspaceState.id();pageValue(scene,"(function(){window.fixtureMark="+JSONObject.quote(marker)+";var e=document.querySelector('#prompt-textarea');e.value='保留活页面的草稿';e.dispatchEvent(new Event('input',{bubbles:true}));document.querySelector('#reading').scrollTop=1200;return 'set';})()");
            pageValue(scene,"(function(){window.foregroundGeneration={parts:['already generated'],done:false};setTimeout(function(){window.foregroundGeneration.parts.push('continued output');window.foregroundGeneration.done=true;},1800);return 'set';})()");
            for(int cycle=0;cycle<10;cycle++){
                scene.onActivity(a->{View selector=description(a.getWindow().getDecorView(),"切换账号，当前：");assertNotNull(selector);assertTrue(selector.performClick());});tapContaining("另一个测试账号");until(()->recoveryPage(scene).optString("owner").equals(other));if(cycle==0)SystemClock.sleep(3000);
                scene.onActivity(a->{View selector=description(a.getWindow().getDecorView(),"切换账号，当前：");assertNotNull(selector);assertTrue(selector.performClick());});tapContaining("本地验收账号");until(()->recoveryPage(scene).optString("owner").equals(account));scene.onActivity(a->assertSame(originalWeb.get(),a.recoveryCurrentWeb()));assertEquals(marker,recoveryPage(scene).getString("mark"));assertEquals("保留活页面的草稿",recoveryPage(scene).getString("draft"));assertEquals("Switching an already loaded page caused navigation",2,loads.get());assertTrue(Math.abs(recoveryPage(scene).getDouble("scroll")-1200)<8);
            }
            JSONObject generated=new JSONObject(pageValue(scene,"JSON.stringify(window.foregroundGeneration)"));assertTrue(generated.getBoolean("done"));assertEquals(2,generated.getJSONArray("parts").length());assertFalse(KeepaliveService.running());
            System.out.println("FOREGROUND_REUSE: 20 account switches, 2 initial main-frame loads, same WebView/draft/scroll/generation context, no background service");
            scene.onActivity(a->{View tabView=description(a.getWindow().getDecorView(),"查看标签页：");assertNotNull(tabView);assertTrue(tabView.performLongClick());});tapNative("关闭标签页");until(()->loads.get()==3&&recoveryPage(scene).optBoolean("ready"));
            scene.onActivity(a->{View tabs=description(a.getWindow().getDecorView(),"查看标签页：");assertNotNull(tabs);assertTrue(tabs.performClick());});tapNative("最近关闭");tapContaining(WorkspaceFiles.read(context.getFilesDir()).find(account).closedTabs.get(0).title);until(()->recoveryPage(scene).optString("mark").equals(marker));scene.onActivity(a->assertSame(originalWeb.get(),a.recoveryCurrentWeb()));assertEquals(3,loads.get());assertEquals("保留活页面的草稿",recoveryPage(scene).getString("draft"));assertTrue(Math.abs(recoveryPage(scene).getDouble("scroll")-1200)<8);screenshot("android-recovery-undo-live-tab.png");
        }finally{MainActivity.handoffFixture=null;}
    }
    private void fontScale(String value)throws Exception{
        try(InputStream input=new android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(value==null?"settings delete system font_scale":"settings put system font_scale "+value))){byte[] buffer=new byte[256];while(input.read(buffer)>=0){}}
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void nativeTextViews(View view,List<TextView> output){
        if(view instanceof WebView||!view.isShown())return;
        if(view instanceof TextView){TextView text=(TextView)view;android.graphics.Rect visible=new android.graphics.Rect();if(text.getGlobalVisibleRect(visible)&&(text.getText().length()>0||text.getHint()!=null&&text.getHint().length()>0))output.add(text);}
        if(view instanceof ViewGroup){ViewGroup group=(ViewGroup)view;for(int i=0;i<group.getChildCount();i++)nativeTextViews(group.getChildAt(i),output);}
    }
    private double luminance(int color){double r=Color.red(color)/255d,g=Color.green(color)/255d,b=Color.blue(color)/255d;return .2126*linear(r)+.7152*linear(g)+.0722*linear(b);}
    private double linear(double value){return value<=.04045?value/12.92:Math.pow((value+.055)/1.055,2.4);}
    private int composite(int foreground,int background){double alpha=Color.alpha(foreground)/255d;return Color.rgb((int)Math.round(Color.red(foreground)*alpha+Color.red(background)*(1-alpha)),(int)Math.round(Color.green(foreground)*alpha+Color.green(background)*(1-alpha)),(int)Math.round(Color.blue(foreground)*alpha+Color.blue(background)*(1-alpha)));}
    private int textBackground(View view){
        List<View> chain=new ArrayList<>();View current=view;while(current!=null){chain.add(current);current=current.getParent() instanceof View?(View)current.getParent():null;}Collections.reverse(chain);int background=Color.WHITE;
        for(View item:chain){int layer=Color.TRANSPARENT;android.graphics.drawable.Drawable drawable=item.getBackground();if(item instanceof Button&&item.getBackgroundTintList()!=null)layer=item.getBackgroundTintList().getColorForState(item.getDrawableState(),Color.TRANSPARENT);else if(drawable instanceof android.graphics.drawable.ColorDrawable)layer=((android.graphics.drawable.ColorDrawable)drawable).getColor();else if(drawable instanceof android.graphics.drawable.GradientDrawable){android.content.res.ColorStateList color=((android.graphics.drawable.GradientDrawable)drawable).getColor();if(color!=null)layer=color.getColorForState(item.getDrawableState(),color.getDefaultColor());}background=composite(layer,background);}return background;
    }
    private float[] auditNativeText(View root){
        List<TextView> views=new ArrayList<>();nativeTextViews(root,views);assertFalse("No native text was rendered",views.isEmpty());float min=Float.MAX_VALUE,required=android.util.TypedValue.applyDimension(android.util.TypedValue.COMPLEX_UNIT_SP,13,root.getResources().getDisplayMetrics());
        for(TextView text:views){String label=String.valueOf(text.getText().length()>0?text.getText():text.getHint());min=Math.min(min,text.getTextSize());assertTrue(label+": native type is below 13sp",text.getTextSize()+.5f>=required);
            if(text.getLayout()!=null)assertTrue(label+": text clips vertically (layout "+text.getLayout().getHeight()+", content "+(text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom())+")",text.getLayout().getHeight()<=text.getHeight()-text.getCompoundPaddingTop()-text.getCompoundPaddingBottom()+2);
            int bg=textBackground(text),fg=composite(text.getText().length()>0?text.getCurrentTextColor():text.getCurrentHintTextColor(),bg);double a=luminance(fg),b=luminance(bg),contrast=(Math.max(a,b)+.05)/(Math.min(a,b)+.05);assertTrue(label+": text contrast "+contrast,contrast>=4.5);
        }return new float[]{views.size(),min,required};
    }
    private void visibleDialogButton(String label){
        android.view.accessibility.AccessibilityNodeInfo root=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();assertNotNull(root);android.graphics.Rect window=new android.graphics.Rect();root.getBoundsInScreen(window);boolean found=false;
        for(android.view.accessibility.AccessibilityNodeInfo node:root.findAccessibilityNodeInfosByText(label))if(label.contentEquals(node.getText()==null?"":node.getText())&&node.isClickable()&&node.isVisibleToUser()){android.graphics.Rect bounds=new android.graphics.Rect();node.getBoundsInScreen(bounds);assertTrue(label+": dialog action outside window",window.contains(bounds));found=true;}
        assertTrue("Dialog action not reachable: "+label,found);
    }
    private void fontEvidence(JSONObject report)throws Exception{
        ContentValues values=new ContentValues();values.put(android.provider.MediaStore.Downloads.DISPLAY_NAME,"readability-fonts-"+context.getResources().getConfiguration().screenWidthDp+"dp.json");values.put(android.provider.MediaStore.Downloads.MIME_TYPE,"application/json");values.put(android.provider.MediaStore.Downloads.RELATIVE_PATH,android.os.Environment.DIRECTORY_DOWNLOADS+"/ProfilesFixtureEvidence");values.put(android.provider.MediaStore.Downloads.IS_PENDING,1);Uri destination=context.getContentResolver().insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,values);assertNotNull(destination);try(OutputStream stream=context.getContentResolver().openOutputStream(destination)){assertNotNull(stream);stream.write(report.toString(2).getBytes(StandardCharsets.UTF_8));}values.clear();values.put(android.provider.MediaStore.Downloads.IS_PENDING,0);context.getContentResolver().update(destination,values,null,null);
    }
    @Test public void nativeUiRemainsReadableAtSystemFontScales()throws Exception{
        String originalScale=android.provider.Settings.System.getString(context.getContentResolver(),android.provider.Settings.System.FONT_SCALE);JSONArray rows=new JSONArray();JSONObject report=new JSONObject().put("api",android.os.Build.VERSION.SDK_INT).put("scope","Native debug UI with synthetic local files and offline WebView fixture; no personal account or real ChatGPT acceptance").put("scales",rows).put("metricColumns",new JSONArray(Arrays.asList("visibleNativeTextCount","minimumTextPx","reference13spPx")));
        byte[] bytes="<!doctype html><meta charset='utf-8'><h1>Font readability fixture</h1>".getBytes(StandardCharsets.UTF_8);AssetLedger ledger=new AssetLedger(context.getFilesDir(),account);JSONObject source=ledger.importCopy(new ByteArrayInputStream(bytes),"可读性检查用的本地网页文件.html","text/html","import",null);
        recoveryWorkspace();WorkspaceState workspace=WorkspaceFiles.read(context.getFilesDir());workspace.find(account).current().title="大字号下仍需清楚展示的对话标题";workspace.find(account).current().customTitle=true;new StateStore(context.getFilesDir()).save(workspace);
        recoveryFixture(new AtomicReference<>(""),new AtomicBoolean(),new AtomicBoolean(),new AtomicInteger());
        AtomicBoolean snapshotOffline=new AtomicBoolean(false);MainActivity.HandoffFixture readabilityLive=MainActivity.handoffFixture;
        MainActivity.handoffFixture=(id,request)->snapshotOffline.get()&&request.isForMainFrame()?new android.webkit.WebResourceResponse("text/html","UTF-8",503,"Service Unavailable",new HashMap<>(),new ByteArrayInputStream("offline".getBytes(StandardCharsets.UTF_8))):readabilityLive.response(id,request);
        try{
            for(float scale:new float[]{1f,1.3f,2f}){
                fontScale(String.valueOf(scale));String suffix=String.valueOf(Math.round(scale*100));JSONObject row=new JSONObject().put("requestedScale",scale);rows.put(row);
                AtomicReference<float[]> metrics=new AtomicReference<>();
                try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class))){
                    until(()->{AtomicBoolean ready=new AtomicBoolean();scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);ready.set(Math.abs(a.getResources().getConfiguration().fontScale-scale)<.02f&&list!=null&&list.getChildCount()>0);});return ready.get();});screenshot("readability-assets-"+suffix+".png");scene.onActivity(a->metrics.set(auditNativeText(a.getWindow().getDecorView())));row.put("assets",new JSONArray(metrics.get()));
                    if(scale==2f){tapNative("交给 GPT");screenshot("readability-handoff-"+suffix+".png");visibleDialogButton("取消");visibleDialogButton("新建对话并发送");tapNative("取消");}
                }
                try(ActivityScenario<AssetWorkbenchActivity> scene=ActivityScenario.launch(screen(AssetWorkbenchActivity.class).putExtra("skills",true))){until(()->{AtomicBoolean ready=new AtomicBoolean();scene.onActivity(a->{ListView list=find(a.getWindow().getDecorView(),ListView.class);ready.set(list!=null&&list.getChildCount()>0);});return ready.get();});if(scale!=1.3f)screenshot("readability-skills-"+suffix+".png");scene.onActivity(a->metrics.set(auditNativeText(a.getWindow().getDecorView())));row.put("skills",new JSONArray(metrics.get()));tapNative("智能体 32");if(scale!=1.3f)screenshot("readability-agents-"+suffix+".png");scene.onActivity(a->metrics.set(auditNativeText(a.getWindow().getDecorView())));row.put("agents",new JSONArray(metrics.get()));}
                try(ActivityScenario<MainActivity> scene=ActivityScenario.launch(new Intent(context,MainActivity.class))){
                    until(()->{AtomicBoolean live=new AtomicBoolean();scene.onActivity(a->live.set(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")==null));return live.get()&&recoveryPage(scene).optBoolean("ready");});if(scale!=1.3f)screenshot("readability-main-"+suffix+".png");scene.onActivity(a->{metrics.set(auditNativeText(a.getWindow().getDecorView()));View tabs=description(a.getWindow().getDecorView(),"查看标签页：");assertNotNull(tabs);assertTrue(tabs.performClick());});row.put("main",new JSONArray(metrics.get()));
                    until(()->{AtomicBoolean ready=new AtomicBoolean();scene.onActivity(a->ready.set(find(a.getWindow().getDecorView(),TabOverview.class)!=null&&find(a.getWindow().getDecorView(),ListView.class).getChildCount()>0));return ready.get();});screenshot("readability-tabs-"+suffix+".png");AtomicInteger width=new AtomicInteger();scene.onActivity(a->{TabOverview overview=find(a.getWindow().getDecorView(),TabOverview.class);metrics.set(auditNativeText(overview));width.set(a.getResources().getConfiguration().screenWidthDp);});row.put("tabs",new JSONArray(metrics.get())).put("screenWidthDp",width.get());tapNative("关闭");
                    if(scale!=1.3f){nativeMenu(scene);screenshot("readability-menu-"+suffix+".png");visibleDialogButton("关闭");android.view.accessibility.AccessibilityNodeInfo menu=InstrumentationRegistry.getInstrumentation().getUiAutomation().getRootInActiveWindow();assertTrue(menu.findAccessibilityNodeInfosByText("保活与诊断").isEmpty());assertFalse(menu.findAccessibilityNodeInfosByText("资产库").isEmpty());assertFalse(menu.findAccessibilityNodeInfosByText("处理记录").isEmpty());tapNative("关闭");}
                    if(scale==2f){nativeAccountPicker(scene);screenshot("readability-account-picker-"+suffix+".png");visibleDialogButton("添加账号");visibleDialogButton("管理当前账号");tapContaining("添加账号");screenshot("readability-account-"+suffix+".png");visibleDialogButton("取消");visibleDialogButton("保存");tapNative("取消");}
                    PageRecoveryStore snapshots=new PageRecoveryStore(context.getFilesDir(),DevicePayloadKeys.recoveryCipher(context));WorkspaceState.Account current=WorkspaceFiles.read(context.getFilesDir()).find(account);until(()->{JSONObject saved=snapshots.load(account,current.storageId,current.activeTab,current.current().url);return saved!=null&&saved.has("page");});
                    snapshotOffline.set(true);scene.onActivity(a->BrowserMemory.get(a).clear());scene.recreate();until(()->{AtomicBoolean shown=new AtomicBoolean();scene.onActivity(a->shown.set(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot")!=null));return shown.get();});
                    if(scale!=1.3f)screenshot("readability-offline-"+suffix+".png");scene.onActivity(a->metrics.set(auditNativeText(a.getWindow().getDecorView().findViewWithTag("studio-offline-snapshot"))));row.put("offlineSnapshot",new JSONArray(metrics.get()));snapshotOffline.set(false);
                }
                assertArrayEquals(bytes,Files.readAllBytes(ledger.verifiedFile(source.getString("id")).toPath()));
            }
            android.content.pm.PackageInfo provider=WebView.getCurrentWebViewPackage();report.put("webView",provider==null?"unknown":provider.packageName+" "+provider.versionName);fontEvidence(report);
        }finally{MainActivity.handoffFixture=null;fontScale(originalScale);}
    }
}
