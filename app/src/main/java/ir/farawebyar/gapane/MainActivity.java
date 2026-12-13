package ir.farawebyar.gapane;

import android.app.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.graphics.Color;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.concurrent.*;
import ir.farawebyar.gapane.data.api.ApiClient;
import ir.farawebyar.gapane.data.model.Site;
import ir.farawebyar.gapane.security.SecureStorage;
import ir.farawebyar.gapane.ui.components.Ui;
import ir.farawebyar.gapane.ui.components.WaveformView;
import android.content.Intent;
import android.net.Uri;
import android.database.Cursor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import android.media.MediaRecorder;
import android.content.pm.PackageManager;
import android.Manifest;

public class MainActivity extends Activity {
    
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final ApiClient api=new ApiClient();
    private SecureStorage storage;
    private JSONArray sites;
    private Site active;
    private LinearLayout root, body;
    private int screenToken=0;
    private static final int REQUEST_PICK_FILE = 2001;
    private int pendingConversationId;
    private String pendingConversationName;
    private Site pendingUploadSite;
    private static final int REQUEST_MIC_PERMISSION = 3001;
    private MediaRecorder mediaRecorder;
    private File voiceFile;
    private boolean isRecording = false;
    private Button voiceButton;
    private WaveformView liveWaveform;
    private TextView recordingClock;
    private LinearLayout recordingPanel;
    private final Handler waveformHandler = new Handler(Looper.getMainLooper());
    private long recordingStartedAt = 0L;
    private int recordingConversationId = 0;
    private String recordingConversationName = "";
    private Site recordingSite;
    private final Runnable waveformTick = new Runnable() {
        @Override public void run() {
            if (!isRecording || mediaRecorder == null || liveWaveform == null) return;
            try { liveWaveform.addAmplitude(mediaRecorder.getMaxAmplitude()); } catch (Exception ignored) { }
            if (recordingClock != null) {
                long seconds = (System.currentTimeMillis() - recordingStartedAt) / 1000L;
                recordingClock.setText(String.format(java.util.Locale.US, "%02d:%02d", seconds / 60, seconds % 60));
            }
            waveformHandler.postDelayed(this, 100);
        }
    };

    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        storage=new SecureStorage(this); sites=storage.load();
        getWindow().setStatusBarColor(Ui.DARK);
        getWindow().setNavigationBarColor(Color.WHITE);
        showSites();
    }
    private void shell(String title, boolean showBack) {
        screenToken++;
        root=new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Ui.BG);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        LinearLayout top=new LinearLayout(this); top.setGravity(Gravity.CENTER_VERTICAL); top.setPadding(18,18,18,18);
        top.setBackgroundColor(Ui.BLUE);
        TextView heading=Ui.label(this,title,19,Color.WHITE,true);
        top.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        if(showBack){ Button back=Ui.button(this,"سایت‌ها"); back.setTextColor(Color.WHITE); back.setBackgroundColor(Color.TRANSPARENT); back.setOnClickListener(v->showSites()); top.addView(back); }
        root.addView(top);
        ScrollView scroll=new ScrollView(this); scroll.setFillViewport(true);
        body=new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(16,16,16,24); body.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        scroll.addView(body); root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        setContentView(root);
        if(android.os.Build.VERSION.SDK_INT>=35) {
            root.setOnApplyWindowInsetsListener((v,insets)->{
                int topInset=insets.getSystemWindowInsetTop(), bottom=insets.getSystemWindowInsetBottom();
                v.setPadding(0,topInset,0,bottom); return insets;
            });
            root.requestApplyInsets();
        }
    }
    private TextView t(String s,int size,boolean bold){return Ui.text(this,s,size,bold);}
    private void save(){try{storage.save(sites);}catch(Exception e){toast("ذخیره اطلاعات امن انجام نشد");}}
    private String normalize(String s){s=s.trim().replaceAll("/+$",""); return s.matches("(?i)^https://.+")?s:"";}
    private void showSites(){
        active=null; shell("گپانه  |  مدیریت گفتگوها",false);
        body.addView(t("سایت‌های متصل",22,true));
        body.addView(Ui.label(this,"همه گفتگوهای سایت‌ها را از یک‌جا مدیریت کن.",14,Ui.MUTED,false));
        Ui.space(body,12);
        for(int i=0;i<sites.length();i++){
            JSONObject o=sites.optJSONObject(i); if(o==null)continue;
            Site site=Site.fromJson(o);
            LinearLayout card=Ui.card(this);
            TextView name=t(site.name,17,true); card.addView(name);
            card.addView(Ui.label(this,site.base,12,Ui.MUTED,false));
            Button open=Ui.button(this,"مشاهده گفتگوها  ←"); open.setOnClickListener(v->connect(site)); card.addView(open);
            Button remove=Ui.button(this,"حذف اتصال"); remove.setTextColor(Color.rgb(180,65,65));
            remove.setOnClickListener(v->new AlertDialog.Builder(this).setMessage("اتصال این سایت از اپ حذف شود؟").setNegativeButton("انصراف",null).setPositiveButton("حذف",(d,w)->removeSite(site.base)).show());
            card.addView(remove); body.addView(card); Ui.space(body,10);
        }
        Button add=Ui.button(this,"＋ افزودن سایت جدید"); add.setTextColor(Color.WHITE); add.setBackground(Ui.bg(Ui.BLUE,18));
        add.setOnClickListener(v->addSiteDialog()); body.addView(add);
        Ui.space(body,10);
        body.addView(Ui.label(this,"برای اتصال، از Application Password وردپرس استفاده کن؛ رمز اصلی حساب را وارد نکن.",13,Ui.MUTED,false));
    }
    private void removeSite(String base){
        JSONArray next=new JSONArray();
        for(int i=0;i<sites.length();i++){JSONObject o=sites.optJSONObject(i);if(o!=null&&!o.optString("base").equals(base))next.put(o);}
        sites=next;save();showSites();
    }
    private void addSiteDialog(){
        LinearLayout form=new LinearLayout(this);form.setOrientation(1);form.setPadding(8,8,8,8);
        EditText url=Ui.field(this,"آدرس سایت، مانند https://example.com",false);
        EditText user=Ui.field(this,"نام کاربری وردپرس",false);
        EditText pass=Ui.field(this,"Application Password",true);
        form.addView(url);Ui.space(form,8);form.addView(user);Ui.space(form,8);form.addView(pass);
        AlertDialog dialog=new AlertDialog.Builder(this).setTitle("اتصال سایت جدید").setView(form)
            .setNegativeButton("انصراف",null).setPositiveButton("اتصال",null).create();
        dialog.setOnShowListener(x->dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v->{
            String base=normalize(url.getText().toString()), username=user.getText().toString().trim(), password=pass.getText().toString().trim();
            if(base.isEmpty()||username.isEmpty()||password.isEmpty()){toast("آدرس HTTPS، نام کاربری و Application Password را وارد کن.");return;}
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            io.execute(()->{
                try{
                    JSONObject siteData=api.request(base,username,password,"GET","/wp-json/gapane/v1/site",null);
                    String siteName=siteData.optString("name",base);
                    Site newSite=new Site(siteName,base,username,password);
                    runOnUiThread(()->{
                        try{sites.put(newSite.toJson());save();dialog.dismiss();showSites();toast("سایت با موفقیت متصل شد.");}
                        catch(Exception e){dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);toast("ذخیره سایت انجام نشد.");}
                    });
                }catch(Exception e){runOnUiThread(()->{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);toast("اتصال ناموفق: "+e.getMessage());});}
            });
        }));
        dialog.show();
    }
    private void connect(Site site){
        active=site; loadConversations(false);
    }
    private void loadConversations(boolean archived){
        if(active==null)return;
        final Site site=active;
        shell("گپانه",true);
        LinearLayout header=new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL); header.setPadding(4,4,4,12);
        TextView title=t(archived?"بایگانی گفتگوها":"همه گفتگوها",21,true);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        Button refresh=Ui.button(this,"↻"); refresh.setTextSize(20); refresh.setBackground(Ui.bg(Color.WHITE,50)); header.addView(refresh);
        body.addView(header);
        EditText search=Ui.field(this,"جست‌وجوی نام یا پیام…",false); body.addView(search); Ui.space(body,8);
        LinearLayout filters=new LinearLayout(this); filters.setGravity(Gravity.CENTER_VERTICAL);
        Button all=Ui.button(this,"همه"); Button opened=Ui.button(this,"باز"); Button closed=Ui.button(this,"بسته");
        for(Button b:new Button[]{all,opened,closed}){b.setBackground(Ui.bg(Color.WHITE,18));b.setTextColor(Ui.DARK);filters.addView(b,new LinearLayout.LayoutParams(0,42,1));}
        body.addView(filters); Ui.space(body,8);
        LinearLayout list=new LinearLayout(this);list.setOrientation(LinearLayout.VERTICAL);body.addView(list);
        final JSONArray[] dataHolder={new JSONArray()}; final String[] statusFilter={"all"};
        Runnable render=()->{
            list.removeAllViews(); String q=search.getText().toString().trim().toLowerCase(java.util.Locale.ROOT); int shown=0;
            JSONArray arr=dataHolder[0];
            for(int i=0;i<arr.length();i++){
                JSONObject c=arr.optJSONObject(i);if(c==null)continue;
                String st=c.optString("status","open"); if(!statusFilter[0].equals("all")&&!statusFilter[0].equals(st))continue;
                String name=c.optString("visitor_name","بازدیدکننده"), msg=c.optString("last_message","");
                if(!q.isEmpty()&&!name.toLowerCase(java.util.Locale.ROOT).contains(q)&&!msg.toLowerCase(java.util.Locale.ROOT).contains(q))continue;
                int id=c.optInt("id"); LinearLayout row=new LinearLayout(this);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(12,10,12,10);row.setBackground(Ui.bg(Color.WHITE,18));
                TextView avatar=Ui.label(this,name.isEmpty()?"گ":name.substring(0,1),20,Color.WHITE,true);avatar.setGravity(Gravity.CENTER);avatar.setBackground(Ui.bg(new int[]{0xff229ed9,0xff35a58b,0xff7c68b3,0xffd18a42}[i%4],60));
                row.addView(avatar,new LinearLayout.LayoutParams(48,48)); Ui.spaceHorizontal(row,10);
                LinearLayout details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);
                LinearLayout nameLine=new LinearLayout(this);nameLine.setGravity(Gravity.CENTER_VERTICAL);
                TextView nm=t(name,16,true);nameLine.addView(nm,new LinearLayout.LayoutParams(0,-2,1));
                TextView time=Ui.label(this,c.optString("updated_at",""),10,Ui.MUTED,false);nameLine.addView(time);details.addView(nameLine);
                TextView preview=Ui.label(this,msg.isEmpty()?"بدون پیام":msg,13,Ui.MUTED,false);preview.setMaxLines(1);preview.setEllipsize(android.text.TextUtils.TruncateAt.END);details.addView(preview);
                TextView state=Ui.label(this,st.equals("closed")?"بسته":"فعال",10,st.equals("closed")?Ui.MUTED:Ui.TEAL,true);details.addView(state);
                row.addView(details,new LinearLayout.LayoutParams(0,-2,1));
                if(c.optBoolean("unread")){TextView badge=Ui.label(this,"●",13,Ui.BLUE,true);row.addView(badge);}
                row.setOnClickListener(v->openConversation(id,name));
                LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(-1,-2);rp.bottomMargin=8;list.addView(row,rp);shown++;
            }
            if(shown==0)list.addView(Ui.label(this,"گفتگویی مطابق جست‌وجو پیدا نشد.",14,Ui.MUTED,false));
        };
        all.setOnClickListener(v->{statusFilter[0]="all";render.run();}); opened.setOnClickListener(v->{statusFilter[0]="open";render.run();}); closed.setOnClickListener(v->{statusFilter[0]="closed";render.run();});
        search.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int st,int count,int after){}public void onTextChanged(CharSequence s,int st,int before,int count){render.run();}public void afterTextChanged(android.text.Editable e){}});
        refresh.setOnClickListener(v->loadConversations(archived));
        list.addView(Ui.label(this,"در حال دریافت گفتگوها…",13,Ui.MUTED,false));
        io.execute(()->{try{
            JSONObject result=api.request(site.base,site.username,site.password,"GET","/wp-json/gapane/v1/conversations?page=1&per_page=100"+(archived?"&archived=1":""),null);
            Object raw=result.opt("items"); final JSONArray items=raw instanceof JSONArray?(JSONArray)raw:(raw instanceof JSONObject?((JSONObject)raw).optJSONArray("items"):null);
            runOnUiThread(()->{if(active!=site)return;dataHolder[0]=items==null?new JSONArray():items;render.run();});
        }catch(Exception e){runOnUiThread(()->{if(active==site){list.removeAllViews();list.addView(Ui.label(this,"خطا در دریافت گفتگوها: "+e.getMessage(),13,Color.RED,false));}});}});
    }
    private String keys(JSONObject o){java.util.Iterator<String> it=o.keys();StringBuilder b=new StringBuilder();while(it.hasNext()){if(b.length()>0)b.append(", ");b.append(it.next());}return b.toString();}
    
private void openConversation(int id, String name) {
    if(active==null)return;
    final Site site=active;
    shell("گفتگو",true);
    LinearLayout chatHeader=new LinearLayout(this);chatHeader.setGravity(Gravity.CENTER_VERTICAL);chatHeader.setPadding(10,8,10,10);chatHeader.setBackground(Ui.bg(Color.WHITE,18));
    TextView avatar=Ui.label(this,name.isEmpty()?"گ":name.substring(0,1),19,Color.WHITE,true);avatar.setGravity(Gravity.CENTER);avatar.setBackground(Ui.bg(0xff229ed9,60));chatHeader.addView(avatar,new LinearLayout.LayoutParams(44,44));Ui.spaceHorizontal(chatHeader,10);
    LinearLayout headText=new LinearLayout(this);headText.setOrientation(LinearLayout.VERTICAL);headText.addView(t(name,16,true));headText.addView(Ui.label(this,"گفتگوی پشتیبانی",11,Ui.MUTED,false));chatHeader.addView(headText,new LinearLayout.LayoutParams(0,-2,1));
    Button info=Ui.button(this,"⋮");info.setTextSize(22);info.setBackgroundColor(Color.TRANSPARENT);chatHeader.addView(info);body.addView(chatHeader);Ui.space(body,8);
    TextView pageInfo=Ui.label(this,"در حال دریافت اطلاعات گفتگو…",11,Ui.MUTED,false);body.addView(pageInfo);
    ScrollView messageScroll=new ScrollView(this);messageScroll.setFillViewport(false);LinearLayout messages=new LinearLayout(this);messages.setOrientation(LinearLayout.VERTICAL);messages.setPadding(4,8,4,12);messages.setBackground(Ui.bg(0xffe9eef2,18));messageScroll.addView(messages);body.addView(messageScroll,new LinearLayout.LayoutParams(-1,0,1));
    io.execute(()->{try{
        JSONObject data=api.request(site.base,site.username,site.password,"GET","/wp-json/gapane/v1/conversations/"+id+"/messages",null);
        JSONArray msgs=data.optJSONArray("messages");JSONObject conv=data.optJSONObject("conversation");
        runOnUiThread(()->{if(active!=site)return;
            if(conv!=null){String phone=conv.optString("visitor_phone","");String source=conv.optString("source_title",conv.optString("source_url",""));String current=conv.optString("current_title",conv.optString("current_url",""));pageInfo.setText((phone.isEmpty()?"":"تلفن: "+phone+"  •  ")+"صفحه شروع: "+source+"  •  صفحه فعلی: "+current);info.setOnClickListener(v->new AlertDialog.Builder(this).setTitle("اطلاعات بازدیدکننده").setMessage("نام: "+name+"\nتلفن: "+phone+"\nصفحه شروع گفتگو: "+source+"\nصفحه فعلی: "+current).setPositiveButton("بستن",null).show());}
            messages.removeAllViews();
            if(msgs==null||msgs.length()==0)messages.addView(Ui.label(this,"هنوز پیامی ارسال نشده است.",13,Ui.MUTED,false));
            String previousDate="";
            if(msgs!=null)for(int i=0;i<msgs.length();i++){
                JSONObject m=msgs.optJSONObject(i);if(m==null)continue;boolean admin="admin".equals(m.optString("sender"));String created=m.optString("created_at","");String date=created.length()>=10?created.substring(0,10):"";
                if(!date.isEmpty()&&!date.equals(previousDate)){TextView sep=Ui.label(this,date,10,Ui.MUTED,true);sep.setGravity(Gravity.CENTER);sep.setBackground(Ui.bg(0xffdce6ec,20));LinearLayout.LayoutParams sp=new LinearLayout.LayoutParams(-2,-2);sp.gravity=Gravity.CENTER;sp.setMargins(0,8,0,10);messages.addView(sep,sp);previousDate=date;}
                LinearLayout line=new LinearLayout(this);line.setGravity(admin?Gravity.RIGHT:Gravity.LEFT);
                LinearLayout bubble=new LinearLayout(this);bubble.setOrientation(LinearLayout.VERTICAL);bubble.setPadding(13,9,13,7);bubble.setBackground(Ui.bg(admin?0xffd9fdd3:Color.WHITE,16));
                String msg=m.optString("message","");if(!msg.isEmpty()){TextView content=t(msg,15,false);content.setGravity(Gravity.RIGHT);bubble.addView(content);}
                String attachmentUrl=m.optString("attachment_url","");String attachmentName=m.optString("attachment_name","فایل پیوست");String mime=m.optString("attachment_mime","");
                if(!attachmentUrl.isEmpty()){Button attachment=Ui.button(this,(mime.startsWith("image/")?"▧ ":mime.startsWith("audio/")?"♫ ":"📎 ")+attachmentName);attachment.setTextColor(Ui.BLUE);attachment.setBackgroundColor(Color.TRANSPARENT);attachment.setOnClickListener(v->{try{Intent it=new Intent(Intent.ACTION_VIEW,Uri.parse(attachmentUrl));if(!mime.isEmpty())it.setDataAndType(Uri.parse(attachmentUrl),mime);startActivity(it);}catch(Exception ex){toast("باز کردن فایل ممکن نیست.");}});bubble.addView(attachment);}
                LinearLayout foot=new LinearLayout(this);foot.setGravity(Gravity.CENTER_VERTICAL|Gravity.RIGHT);TextView stamp=Ui.label(this,created.length()>16?created.substring(11,16):created,10,Ui.MUTED,false);foot.addView(stamp);
                if(admin){TextView tick=Ui.label(this,m.optInt("read_by_visitor")==1?"  ✓✓":"  ✓",12,m.optInt("read_by_visitor")==1?0xff168ac2:Ui.MUTED,true);foot.addView(tick);}
                bubble.addView(foot);line.addView(bubble,new LinearLayout.LayoutParams(-2,-2));LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.setMargins(0,2,0,7);messages.addView(line,lp);
                bubble.setOnLongClickListener(v->{String[] actions=admin?new String[]{"کپی متن","حذف پیام"}:new String[]{"کپی متن"};new AlertDialog.Builder(this).setItems(actions,(d,which)->{if(which==0){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("message",msg));toast("متن کپی شد");}else if(which==1){new AlertDialog.Builder(this).setMessage("این پیام حذف شود؟").setNegativeButton("انصراف",null).setPositiveButton("حذف",(dd,w)->deleteMessage(id,m.optInt("id"),name)).show();}}).show();return true;});
            }
            messageScroll.post(()->messageScroll.fullScroll(View.FOCUS_DOWN));
        });
    }catch(Exception e){runOnUiThread(()->pageInfo.setText("خطا در دریافت پیام‌ها: "+e.getMessage()));}});
    LinearLayout composer=new LinearLayout(this);composer.setGravity(Gravity.CENTER_VERTICAL);composer.setPadding(6,7,6,7);composer.setBackground(Ui.bg(Color.WHITE,24));
    Button attach=Ui.button(this,"＋");attach.setTextSize(21);attach.setBackgroundColor(Color.TRANSPARENT);composer.addView(attach);
    EditText reply=new EditText(this);reply.setHint("پیام…");reply.setTextSize(15);reply.setMinLines(1);reply.setMaxLines(4);reply.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);reply.setBackgroundColor(Color.TRANSPARENT);composer.addView(reply,new LinearLayout.LayoutParams(0,-2,1));
    Button send=Ui.button(this,"➤");send.setTextColor(Color.WHITE);send.setTextSize(18);send.setBackground(Ui.bg(0xff229ed9,60));composer.addView(send,new LinearLayout.LayoutParams(44,44));
    voiceButton=Ui.button(this,"🎙");voiceButton.setTextSize(18);voiceButton.setBackgroundColor(Color.TRANSPARENT);composer.addView(voiceButton);
    LinearLayout voicePanel=new LinearLayout(this);voicePanel.setGravity(Gravity.CENTER_VERTICAL);voicePanel.setPadding(10,4,10,4);voicePanel.setBackground(Ui.bg(Color.WHITE,16));
    recordingPanel=voicePanel;recordingClock=Ui.label(this,"00:00",12,Ui.MUTED,true);voicePanel.addView(recordingClock);liveWaveform=new WaveformView(this);voicePanel.addView(liveWaveform,new LinearLayout.LayoutParams(0,40,1));TextView recHint=Ui.label(this,"در حال ضبط",11,0xffd64b4b,true);voicePanel.addView(recHint);voicePanel.setVisibility(View.GONE);body.addView(voicePanel);body.addView(composer);Ui.space(body,5);
    voiceButton.setOnClickListener(v->{if(isRecording){stopVoiceRecording();}else{recordingConversationId=id;recordingConversationName=name;recordingSite=site;startVoiceRecording(voicePanel);}});
    send.setOnClickListener(v->{String msg=reply.getText().toString().trim();if(msg.isEmpty())return;send.setEnabled(false);io.execute(()->{try{JSONObject p=new JSONObject();p.put("message",msg);api.request(site.base,site.username,site.password,"POST","/wp-json/gapane/v1/conversations/"+id+"/reply",p);runOnUiThread(()->openConversation(id,name));}catch(Exception e){runOnUiThread(()->{send.setEnabled(true);toast("ارسال ناموفق: "+e.getMessage());});}});});
    attach.setOnClickListener(v->{pendingConversationId=id;pendingConversationName=name;pendingUploadSite=site;Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);intent.addCategory(Intent.CATEGORY_OPENABLE);intent.setType("*/*");startActivityForResult(intent,REQUEST_PICK_FILE);});
    LinearLayout actions=new LinearLayout(this);actions.setGravity(Gravity.CENTER);Button close=Ui.button(this,"بستن گفتگو");Button reopen=Ui.button(this,"بازگشایی");Button archive=Ui.button(this,"بایگانی");actions.addView(close);actions.addView(reopen);actions.addView(archive);body.addView(actions);
    close.setOnClickListener(v->setStatus(id,"closed"));reopen.setOnClickListener(v->setStatus(id,"open"));archive.setOnClickListener(v->archive(id));
}

private void startVoiceRecording(LinearLayout panel) {
    if (android.os.Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQUEST_MIC_PERMISSION);
        return;
    }
    try {
        voiceFile = File.createTempFile("gapane_voice_", ".m4a", getCacheDir());
        mediaRecorder = new MediaRecorder();
        mediaRecorder.setAudioSource(MediaRecorder.AudioSource.MIC);
        mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
        mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
        mediaRecorder.setAudioEncodingBitRate(128000);
        mediaRecorder.setAudioSamplingRate(44100);
        mediaRecorder.setOutputFile(voiceFile.getAbsolutePath());
        mediaRecorder.prepare(); mediaRecorder.start();
        isRecording = true; recordingStartedAt = System.currentTimeMillis();
        if (liveWaveform != null) liveWaveform.clear();
        if (panel != null) panel.setVisibility(View.VISIBLE);
        if (voiceButton != null) { voiceButton.setText("■"); voiceButton.setTextColor(Color.RED); }
        waveformHandler.post(waveformTick);
    } catch (Exception e) {
        isRecording = false;
        if (mediaRecorder != null) { try { mediaRecorder.release(); } catch (Exception ignored) {} mediaRecorder = null; }
        toast("شروع ضبط صدا ناموفق بود: " + e.getMessage());
    }
}

private void stopVoiceRecording() {
    if (!isRecording) return;
    isRecording = false; waveformHandler.removeCallbacks(waveformTick);
    try { if (mediaRecorder != null) { mediaRecorder.stop(); mediaRecorder.release(); } }
    catch (Exception e) { toast("ضبط صدا کامل نشد؛ دوباره تلاش کن."); if (voiceFile != null) voiceFile.delete(); }
    finally { mediaRecorder = null; }
    if (voiceButton != null) { voiceButton.setText("🎙"); voiceButton.setTextColor(Ui.TEXT); }
    if (voiceFile == null || !voiceFile.exists() || voiceFile.length() == 0 || recordingSite == null) return;
    final File upload = voiceFile; final Site site = recordingSite; final int cid = recordingConversationId; final String cname = recordingConversationName;
    toast("در حال ارسال پیام صوتی…");
    io.execute(() -> { try {
        api.uploadFile(site.base,site.username,site.password,"/wp-json/gapane/v1/conversations/"+cid+"/upload",upload,"audio/mp4","");
        runOnUiThread(() -> { if (active == site) { toast("پیام صوتی ارسال شد."); openConversation(cid,cname); } });
    } catch (Exception e) { runOnUiThread(() -> toast("ارسال ویس ناموفق بود: "+e.getMessage())); }
      finally { if (upload.exists()) upload.delete(); }
    });
}

@Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
    super.onRequestPermissionsResult(requestCode,permissions,grantResults);
    if (requestCode == REQUEST_MIC_PERMISSION) {
        if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) startVoiceRecording(recordingPanel);
        else toast("برای ضبط پیام صوتی باید اجازه دسترسی به میکروفون را بدهی.");
    }
}

private void deleteMessage(int conversationId,int messageId,String name){
    Site site=active;if(site==null)return;io.execute(()->{try{api.request(site.base,site.username,site.password,"DELETE","/wp-json/gapane/v1/conversations/"+conversationId+"/messages/"+messageId,null);runOnUiThread(()->{toast("پیام حذف شد");openConversation(conversationId,name);});}catch(Exception e){runOnUiThread(()->toast("حذف پیام ناموفق بود: "+e.getMessage()));}});
}

@Override
protected void onActivityResult(int requestCode, int resultCode, Intent data) {
    super.onActivityResult(requestCode, resultCode, data);

    if (requestCode != REQUEST_PICK_FILE || resultCode != RESULT_OK || data == null) {
        return;
    }

    Uri uri = data.getData();
    if (uri == null || pendingUploadSite == null) return;

    final Site site = pendingUploadSite;
    final int conversationId = pendingConversationId;
    final String conversationName = pendingConversationName;

    toast("در حال آماده‌سازی فایل…");

    io.execute(() -> {
        File tempFile = null;

        try {
            String fileName = getFileName(uri);
            String mimeType = getContentResolver().getType(uri);

            if (mimeType == null || mimeType.isEmpty()) {
                mimeType = "application/octet-stream";
            }

            String suffix = ".tmp";
            int dot = fileName.lastIndexOf(".");
            if (dot >= 0 && dot < fileName.length() - 1) {
                suffix = fileName.substring(dot);
                if (suffix.length() > 10) suffix = ".tmp";
            }

            tempFile = File.createTempFile("gapane_upload_", suffix, getCacheDir());

            try (
                InputStream input = getContentResolver().openInputStream(uri);
                FileOutputStream output = new FileOutputStream(tempFile)
            ) {
                if (input == null) {
                    throw new Exception("خواندن فایل امکان‌پذیر نیست.");
                }

                byte[] buffer = new byte[8192];
                int count;
                long total = 0;

                while ((count = input.read(buffer)) != -1) {
                    total += count;

                    if (total > 10L * 1024 * 1024) {
                        throw new Exception("حجم فایل نباید بیشتر از ۱۰ مگابایت باشد.");
                    }

                    output.write(buffer, 0, count);
                }
            }

            String path = "/wp-json/gapane/v1/conversations/"
                + conversationId + "/upload";

            api.uploadFile(
                site.base,
                site.username,
                site.password,
                path,
                tempFile,
                mimeType,
                ""
            );

            runOnUiThread(() -> {
                if (active == site) {
                    toast("فایل با موفقیت ارسال شد.");
                    openConversation(conversationId, conversationName);
                }
            });

        } catch (Exception e) {
            String error = e.getMessage();
            runOnUiThread(() -> toast("ارسال فایل ناموفق: " + error));

        } finally {
            if (tempFile != null && tempFile.exists()) {
                tempFile.delete();
            }
        }
    });
}

private String getFileName(Uri uri) {
    String result = "attachment";

    try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
        if (cursor != null && cursor.moveToFirst()) {
            int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);

            if (index >= 0) {
                String name = cursor.getString(index);
                if (name != null && !name.trim().isEmpty()) {
                    result = name;
                }
            }
        }
    } catch (Exception ignored) {
    }

    return result;
}

    private void setStatus(int id,String status){
        Site site=active;if(site==null)return;
        io.execute(()->{try{JSONObject p=new JSONObject();p.put("status",status);api.request(site.base,site.username,site.password,"POST","/wp-json/gapane/v1/conversations/"+id+"/status",p);
            runOnUiThread(()->{toast("وضعیت گفتگو به‌روزرسانی شد");loadConversations(false);});
        }catch(Exception e){runOnUiThread(()->toast(e.getMessage()));}});
    }
    private void archive(int id){
        Site site=active;if(site==null)return;
        io.execute(()->{try{api.request(site.base,site.username,site.password,"POST","/wp-json/gapane/v1/conversations/"+id+"/archive",new JSONObject());
            runOnUiThread(()->{toast("گفتگو بایگانی شد");loadConversations(false);});
        }catch(Exception e){runOnUiThread(()->toast("بایگانی ناموفق: "+e.getMessage()));}});
    }
    private void toast(String s){Toast.makeText(this,s,Toast.LENGTH_LONG).show();}
    @Override protected void onDestroy(){waveformHandler.removeCallbacks(waveformTick);if(mediaRecorder!=null){try{mediaRecorder.stop();}catch(Exception ignored){}try{mediaRecorder.release();}catch(Exception ignored){}mediaRecorder=null;}super.onDestroy();io.shutdown();}
}
