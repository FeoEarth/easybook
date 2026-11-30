package com.feoearth.easybook.glass;

import com.feoearth.easybook.R;
import android.animation.ValueAnimator;
import android.app.Activity;
import android.graphics.*;
import android.graphics.drawable.*;
import android.os.PowerManager;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.webkit.WebView;
import android.widget.*;
import org.json.JSONObject;
import org.json.JSONArray;
import java.util.function.BooleanSupplier;

/** Shared native QWEA0 glass menus. The WebView owns every actual command. API 33+. */
public final class NativeGlassMenu {
    private final Activity activity;
    private final FrameLayout root;
    public final GlassBackdrop backdrop;
    private final WebView web;
    private final BooleanSupplier valid;
    private FrameLayout shield;
    public GlassSurface surface;
    private LinearLayout rows;
    private JSONObject state;
    private boolean sort,closing,disabled,renderingFailed;
    private View oldFocus;
    private final FormatGlassFrame formatFrame,toolbarFrame,moveFrame,syncFrame;private final FormatGlassFrame[] dockFrames,pdfFrames,chromeFrames;
    private EditText linkInput;
    private final java.util.ArrayList<PaletteSwatch> paletteSwatches=new java.util.ArrayList<>();
    private String pendingCommand;
    private String pendingValue;
    private boolean panel(){return state!=null&&!state.optString("kind","list").equals("list");}
    private boolean linkPanel(){return state!=null&&"link".equals(state.optString("kind"));}
    public NativeGlassMenu(Activity activity,FrameLayout root,WebView web,BooleanSupplier valid){
        this.activity=activity;this.root=root;this.web=web;this.valid=valid;
        backdrop=new GlassBackdrop(activity);
        formatFrame=new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid);
        toolbarFrame=new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,true);
        moveFrame=new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"move");
        syncFrame=new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"sync");
        dockFrames=new FormatGlassFrame[]{new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"DockSearch"),new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"DockFolder"),new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"DockCompose")};
        pdfFrames=new FormatGlassFrame[8];for(int i=0;i<pdfFrames.length;i++)pdfFrames[i]=new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"Pdf"+i);
        chromeFrames=new FormatGlassFrame[3];for(int i=0;i<chromeFrames.length;i++)chromeFrames[i]=new FormatGlassFrame(activity,root,web,backdrop,this::captureCurrent,valid,"Chrome"+i);
    }
    private int dp(float x){return Math.round(x*activity.getResources().getDisplayMetrics().density);}
    public boolean isShowing(){return shield!=null;}
    public boolean show(JSONObject input){
        if("format".equals(input.optString("kind")))return false;
        if(disabled||!valid.getAsBoolean()||!root.isHardwareAccelerated()||web.getWidth()<dp(240)||web.getHeight()<dp(280)||((PowerManager)activity.getSystemService(Activity.POWER_SERVICE)).isPowerSaveMode())return false;
        if(isShowing())return true;
        state=input;sort=false;closing=false;pendingCommand=null;linkInput=null;boolean dark=input.optBoolean("dark");
        oldFocus=root.findFocus();
        shield=new FrameLayout(activity);shield.setTag("native-glass-shield");shield.setFocusableInTouchMode(true);shield.setClickable(true);
        shield.setOnClickListener(v->dismiss(false));
        if(linkPanel())shield.setBackgroundColor(dark?0x66000000:0x48000000);
        try{surface=new GlassSurface(activity,backdrop,dark,()->{disabled=true;renderingFailed=true;dismiss(true);fallback();});}catch(Exception|LinkageError error){disabled=true;shield=null;surface=null;return false;}
        if(linkPanel())surface.useAlertSurface();
        surface.setTag("native-glass-menu");surface.setClickable(true);surface.setOnClickListener(v->{});
        rows=new LinearLayout(activity);rows.setOrientation(LinearLayout.VERTICAL);rows.setPadding(dp(8),dp(8),dp(8),dp(8));
        ScrollView scroll=new ScrollView(activity);scroll.setFillViewport(false);scroll.setVerticalScrollBarEnabled(false);scroll.addView(rows);
        surface.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        populate();
        int width=Math.min(dp(linkPanel()?344:"palette".equals(state.optString("kind"))?280:292),web.getWidth()-dp(24));
        rows.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(web.getHeight()-dp(24),View.MeasureSpec.AT_MOST));
        int height=Math.min(rows.getMeasuredHeight(),web.getHeight()-dp(24));
        float scale=web.getWidth()/(float)Math.max(1,input.optDouble("viewportWidth",web.getWidth()));
        int x=Math.max(dp(12),Math.min(web.getWidth()-width-dp(12),Math.round((float)input.optDouble("right")*scale)-width));
        int y=Math.max(dp(12),Math.min(web.getHeight()-height-dp(12),Math.round((float)input.optDouble("bottom")*scale)+dp(8)));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(width,height);
        if(linkPanel())lp.gravity=Gravity.CENTER;
        else {lp.leftMargin=x;lp.topMargin=y;}
        shield.addView(surface,lp);if(anchored())positionAnchored();
        root.addView(shield,new FrameLayout.LayoutParams(-1,-1));captureCurrent();if(!panel())shield.requestFocus();
        if(!anchored()&&!linkPanel()){surface.setPivotX(width-dp(22));surface.setPivotY(0);}surface.setAlpha(0);surface.setScaleX(.94f);surface.setScaleY(.94f);
        surface.animate().alpha(1).scaleX(1).scaleY(1).setDuration(ValueAnimator.areAnimatorsEnabled()?GlassMaterial.OPEN_MS:0).setInterpolator(new PathInterpolator(.2f,.75f,.25f,1)).start();
        if(linkInput!=null){linkInput.requestFocus();linkInput.setSelection(linkInput.length());
            android.view.inputmethod.InputMethodManager keyboard=activity.getSystemService(android.view.inputmethod.InputMethodManager.class);
            EditText field=linkInput;
            if(keyboard!=null)field.post(()->{if(linkInput==field&&!closing&&field.hasFocus())keyboard.showSoftInput(field,android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);});
        }
        web.evaluateJavascript("document.getElementById('listMore').setAttribute('aria-expanded','true')",null);return true;
    }
    private int ink(){return state.optBoolean("dark")?0xfff4f4f7:0xff1c1c1e;}
    private void populate(){
        rows.removeAllViews();
        if(panel()){populatePanel();return;}
        if(sort){
            row("返回","排序方式","back",()->{sort=false;populate();},false);
            divider();row("按编辑时间","","updated",()->command("sort-updated"),"updated".equals(state.optString("sort")));
            row("按标题","","title",()->command("sort-title"),"title".equals(state.optString("sort")));
        }else{
            row("排序方式","title".equals(state.optString("sort"))?"按标题":"按编辑时间","sort",()->{sort=true;populate();},false);
            row("grid".equals(state.optString("layout"))?"显示为列表":"显示为画廊","","layout",()->command("layout"),false);
            divider();row("选择备忘录","","select",()->command("select"),false);
            row("新建清单","","checklist",()->command("checklist"),false);
        }
    }
    private void divider(){View v=new View(activity);v.setBackgroundColor(state.optBoolean("dark")?0x24ffffff:0x18000000);LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,dp(1));lp.setMargins(dp(12),dp(3),dp(12),dp(3));rows.addView(v,lp);}
    private void row(String title,String subtitle,String id,Runnable action,boolean checked){
        row(title,subtitle,id,action,checked,null,false);
    }
    private void row(String title,String subtitle,String id,Runnable action,boolean checked,String attachmentIcon,boolean danger){
        LinearLayout row=new LinearLayout(activity);row.setTag("native-glass-"+id);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(12),dp(8),dp(12),dp(8));row.setMinimumHeight(dp(subtitle.isEmpty()?50:62));row.setContentDescription(title+(checked?"，已选中":""));
        GradientDrawable normal=new GradientDrawable();normal.setColor(Color.TRANSPARENT);normal.setCornerRadius(dp(16));GradientDrawable mask=new GradientDrawable();mask.setColor(Color.WHITE);mask.setCornerRadius(dp(16));
        row.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(state.optBoolean("dark")?0x2affffff:0x16000000),normal,mask));
        LinearLayout text=new LinearLayout(activity);text.setOrientation(LinearLayout.VERTICAL);TextView label=new TextView(activity);label.setText(title);label.setTextColor(danger?0xffe5484d:ink());label.setTextSize(16);label.setSingleLine(true);text.addView(label);
        if(!subtitle.isEmpty()){TextView small=new TextView(activity);small.setText(subtitle);small.setTextColor(state.optBoolean("dark")?0xffbbbbc2:0xff66666c);small.setTextSize(12);small.setPadding(0,dp(2),0,0);text.addView(small);}
        if(attachmentIcon!=null&&!attachmentIcon.isEmpty()){
            LinearLayout.LayoutParams iconSize=new LinearLayout.LayoutParams(dp(22),dp(22));iconSize.setMarginEnd(dp(12));
            row.addView(new Icon(activity,attachmentIcon,false,ink()),iconSize);
        }
        row.addView(text,new LinearLayout.LayoutParams(0,-2,1));
        if(attachmentIcon==null){
            LinearLayout.LayoutParams iconSize=new LinearLayout.LayoutParams(dp(22),dp(22));iconSize.setMarginStart(dp(10));
            row.addView(new Icon(activity,id,checked,ink()),iconSize);
        }
        row.setFocusable(true);row.setClickable(true);row.setOnClickListener(v->action.run());
        row.setOnTouchListener((v,event)->{if(event.getActionMasked()==MotionEvent.ACTION_DOWN)v.animate().scaleX(.98f).scaleY(.98f).setDuration(ValueAnimator.areAnimatorsEnabled()?90:0).start();else if(event.getActionMasked()==MotionEvent.ACTION_UP||event.getActionMasked()==MotionEvent.ACTION_CANCEL)v.animate().scaleX(1).scaleY(1).setDuration(ValueAnimator.areAnimatorsEnabled()?120:0).start();return false;});
        rows.addView(row,new LinearLayout.LayoutParams(-1,-2));
    }
    public boolean back(){if(!isShowing()){if(syncFrame.surface()!=null){web.evaluateJavascript("window.easybookSyncSurfaceClose&&window.easybookSyncSurfaceClose()",null);return true;}return false;}if(sort){sort=false;populate();}else dismiss(false);return true;}
    public void refreshBackdrop(){
        if(syncFrame.surface()!=null){web.invalidate();backdrop.invalidate();syncFrame.surface().invalidate();}
        for(FormatGlassFrame frame:dockFrames)if(frame.surface()!=null){web.invalidate();backdrop.invalidate();frame.surface().invalidate();}
        for(FormatGlassFrame frame:pdfFrames)if(frame.surface()!=null){web.invalidate();backdrop.invalidate();frame.surface().invalidate();}
        for(FormatGlassFrame frame:chromeFrames)if(frame.surface()!=null){web.invalidate();backdrop.invalidate();frame.surface().invalidate();}
        if(isShowing()&&!closing){web.invalidate();backdrop.invalidate();surface.invalidate();}
        else if(formatFrame.surface()!=null){web.invalidate();backdrop.invalidate();formatFrame.surface().invalidate();}
        if(moveFrame.surface()!=null){web.invalidate();backdrop.invalidate();moveFrame.surface().invalidate();}
        if(toolbarFrame.surface()!=null){web.invalidate();backdrop.invalidate();toolbarFrame.surface().invalidate();}
    }
    public void updateSyncFrame(JSONObject args){if(valid.getAsBoolean())syncFrame.update(args);}
    public void updatePdfFrame(JSONObject args){if(valid.getAsBoolean())pdfFrames[args.optInt("slot")].update(args);}
    public void updateChromeFrame(JSONObject args){if(valid.getAsBoolean())chromeFrames[args.optInt("slot")].update(args);}
    public void updateDockFrame(JSONObject args){if(valid.getAsBoolean())dockFrames[args.optInt("slot")].update(args);}
    public void updateMoveFrame(JSONObject args){if(valid.getAsBoolean())moveFrame.update(args);}
    public void updateToolbarFrame(JSONObject args){if(valid.getAsBoolean())toolbarFrame.update(args);}
    public void updateFormatFrame(JSONObject args){if(valid.getAsBoolean())formatFrame.update(args);}
    public void clearFormatFrame(){syncFrame.dispose();formatFrame.dispose();toolbarFrame.dispose();moveFrame.dispose();for(FormatGlassFrame frame:dockFrames)frame.dispose();for(FormatGlassFrame frame:pdfFrames)frame.dispose();for(FormatGlassFrame frame:chromeFrames)frame.dispose();}
    private void captureCurrent(){android.view.View primary=isShowing()?surface:moveFrame.surface()!=null?moveFrame.surface():formatFrame.surface(),bar=toolbarFrame.surface();java.util.ArrayList<View> consumers=new java.util.ArrayList<>();if(primary!=null)consumers.add(primary);if(syncFrame.surface()!=null)consumers.add(syncFrame.surface());if(bar!=null)consumers.add(bar);for(FormatGlassFrame frame:dockFrames)if(frame.surface()!=null)consumers.add(frame.surface());for(FormatGlassFrame frame:pdfFrames)if(frame.surface()!=null)consumers.add(frame.surface());for(FormatGlassFrame frame:chromeFrames)if(frame.surface()!=null)consumers.add(frame.surface());backdrop.captureConsumers(consumers.toArray(new View[0]));}
    public void onBoundsChanged(){
        syncFrame.boundsChanged();formatFrame.boundsChanged();toolbarFrame.boundsChanged();moveFrame.boundsChanged();for(FormatGlassFrame frame:dockFrames)frame.boundsChanged();for(FormatGlassFrame frame:pdfFrames)frame.boundsChanged();for(FormatGlassFrame frame:chromeFrames)frame.boundsChanged();
        if(!isShowing())return;
        if(anchored()){
            root.post(()->{if(!isShowing()||closing)return;positionAnchored();if(valid.getAsBoolean())web.evaluateJavascript("window.easybookNativeGlassReanchor&&window.easybookNativeGlassReanchor()",null);});return;
        }
        if(!panel()){dismiss(true);return;}
        // Keep native URL input and IME alive while safe-area/keyboard bounds move.
        root.post(()->{if(!isShowing()||closing)return;
            FrameLayout.LayoutParams lp=(FrameLayout.LayoutParams)surface.getLayoutParams();
            int available=Math.max(1,web.getHeight()-dp(24));
            if(linkPanel())lp.width=Math.max(1,Math.min(dp(344),web.getWidth()-dp(24)));
            rows.measure(View.MeasureSpec.makeMeasureSpec(lp.width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(available,View.MeasureSpec.AT_MOST));
            lp.height=Math.min(rows.getMeasuredHeight(),available);
            if(!linkPanel())lp.topMargin=Math.max(dp(12),Math.min(lp.topMargin,web.getHeight()-lp.height-dp(12)));
            surface.setLayoutParams(lp);refreshBackdrop();});
    }
    private boolean anchored(){return state!=null&&state.has("placement");}
    public void updateMenuAnchor(JSONObject input){
        if(!isShowing()||closing||!anchored())return;
        try{for(String field:new String[]{"anchorLeft","anchorTop","anchorRight","anchorBottom","viewportWidth","viewportHeight"})state.put(field,input.getDouble(field));}catch(Exception error){return;}
        positionAnchored();refreshBackdrop();
    }
    private void positionAnchored(){
        if(surface==null||rows==null||!anchored())return;
        float scale=web.getWidth()/(float)Math.max(1,state.optDouble("viewportWidth",web.getWidth()));
        int availableWidth=web.getWidth(),availableHeight=Math.min(web.getHeight(),Math.round((float)state.optDouble("viewportHeight",web.getHeight()/scale)*scale));
        int width=Math.min(dp("palette".equals(state.optString("kind"))?280:292),availableWidth-dp(24));if(width<1||availableHeight<dp(40))return;
        rows.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(0,View.MeasureSpec.UNSPECIFIED));
        int natural=rows.getMeasuredHeight();
        boolean context="context".equals(state.optString("kind"));
        if(context&&valid.getAsBoolean())web.evaluateJavascript("window.easybookNativeContextHeight&&window.easybookNativeContextHeight("+(natural/scale)+")",null);
        int left=Math.round((float)state.optDouble("anchorLeft")*scale),right=Math.round((float)state.optDouble("anchorRight")*scale);
        int top=Math.round((float)state.optDouble("anchorTop")*scale),bottom=Math.round((float)state.optDouble("anchorBottom")*scale);
        int above=Math.max(0,top-dp(20)),below=Math.max(0,availableHeight-bottom-dp(20));
        boolean up=!context&&("above".equals(state.optString("placement"))?(above>=natural||above>=below):(below<natural&&above>below));
        int height=Math.max(1,Math.min(natural,up?above:below));
        int x=Math.max(dp(12),Math.min(availableWidth-width-dp(12),"palette".equals(state.optString("kind"))?(left+right-width)/2:right-width));
        int y=Math.max(dp(12),Math.min(availableHeight-height-dp(12),up?top-height-dp(8):bottom+dp(8)));
        FrameLayout.LayoutParams lp=new FrameLayout.LayoutParams(width,height);lp.leftMargin=x;lp.topMargin=y;surface.setLayoutParams(lp);
        surface.setPivotX(Math.max(0,Math.min(width,(left+right)/2f-x)));surface.setPivotY(up?height:0);
    }
    private void fallback(){if(valid.getAsBoolean())web.evaluateJavascript("window.easybookNativeGlassFallback && window.easybookNativeGlassFallback()",null);}
    private void command(String id){
        if(closing)return;
        pendingCommand=id;pendingValue=linkInput==null?"":linkInput.getText().toString();dismiss(false);
    }
    public void updatePaletteSelection(String color){
        if(!isShowing()||!"palette".equals(state.optString("kind")))return;
        for(PaletteSwatch swatch:paletteSwatches)swatch.choose(swatch.color.equalsIgnoreCase(color));
    }
    private void populatePalette(){
        paletteSwatches.clear();JSONArray items=state.optJSONArray("items");if(items==null)return;
        int width=Math.min(dp(280),web.getWidth()-dp(24));
        int columns=Math.max(1,Math.min(5,(width-dp(32))/dp(44)));
        GridLayout grid=new GridLayout(activity);grid.setColumnCount(columns);grid.setPadding(dp(4),0,dp(4),dp(4));rows.addView(grid,new LinearLayout.LayoutParams(-1,-2));
        JSONObject remove=null;int count=0;
        for(int i=0;i<items.length();i++){
            JSONObject item=items.optJSONObject(i);if(item==null)continue;
            String color=item.optString("color");if(color.isEmpty()){remove=item;continue;}
            PaletteSwatch swatch=new PaletteSwatch(color,item.optString("label"),item.optBoolean("checked"));
            swatch.setOnClickListener(v->command(item.optString("id")));paletteSwatches.add(swatch);
            GridLayout.LayoutParams cell=new GridLayout.LayoutParams(GridLayout.spec(count/columns),GridLayout.spec(count%columns,1f));cell.width=0;cell.height=dp(48);grid.addView(swatch,cell);count++;
        }
        if(remove!=null){String id=remove.optString("id");row("移除高亮","",id,()->command(id),false);}
    }
    private final class PaletteSwatch extends View {
        final String color,label;private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);private final Path check=new Path();private boolean chosen;
        PaletteSwatch(String color,String label,boolean checked){
            super(activity);this.color=color;this.label=label;setMinimumWidth(dp(44));setFocusable(true);setClickable(true);
            GradientDrawable mask=new GradientDrawable();mask.setShape(GradientDrawable.OVAL);mask.setColor(Color.WHITE);
            setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(state.optBoolean("dark")?0x24ffffff:0x18000000),null,mask));choose(checked);
        }
        void choose(boolean value){chosen=value;setSelected(value);setContentDescription(label+(value?"，已选中":""));invalidate();}
        @Override protected void onDraw(Canvas canvas){
            super.onDraw(canvas);float x=getWidth()/2f,y=getHeight()/2f;
            paint.setStyle(Paint.Style.FILL);paint.setColor(Color.parseColor(color));canvas.drawCircle(x,y,dp(13),paint);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(dp(chosen?1.8f:.6f));paint.setColor(chosen?ink():0x55888888);canvas.drawCircle(x,y,dp(chosen?17:13),paint);
            if(chosen){paint.setColor(0xff1c1c1e);paint.setStrokeWidth(dp(1.7f));paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);check.rewind();check.moveTo(x-dp(5),y);check.lineTo(x-dp(1),y+dp(4));check.lineTo(x+dp(6),y-dp(4));canvas.drawPath(check,paint);}
        }
    }
    private void populatePanel(){
        if(linkPanel()){populateLink();return;}
        LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);header.setPadding(dp(12),dp(4),dp(4),dp(6));
        TextView title=new TextView(activity);title.setText(state.optString("title","操作"));title.setTextColor(ink());title.setTextSize(18);title.setTypeface(null,Typeface.BOLD);
        header.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        boolean attachment="attachment".equals(state.optString("kind"));
        if(attachment){
            FrameLayout close=new FrameLayout(activity);close.setContentDescription("关闭");close.setFocusable(true);
            close.addView(new Icon(activity,"close",false,ink()),new FrameLayout.LayoutParams(dp(22),dp(22),Gravity.CENTER));
            close.setOnClickListener(v->dismiss(false));header.addView(close,new LinearLayout.LayoutParams(dp(44),dp(44)));
        }else{
            TextView close=new TextView(activity);close.setText("×");close.setTextSize(25);close.setTextColor(ink());close.setGravity(Gravity.CENTER);close.setContentDescription("关闭");close.setOnClickListener(v->dismiss(false));header.addView(close,new LinearLayout.LayoutParams(dp(44),dp(44)));
        }
        rows.addView(header);
        if(state.optString("kind").equals("palette")){populatePalette();return;}
        JSONArray items=state.optJSONArray("items");if(items==null)return;
        for(int i=0;i<items.length();i++){
            JSONObject item=items.optJSONObject(i);if(item==null)continue;
            String id=item.optString("id"),label=item.optString("label");
            row(label,item.optString("subtitle"),id,()->command(id),item.optBoolean("checked"),attachment?item.optString("icon"):null,item.optBoolean("danger"));
            View row=rows.getChildAt(rows.getChildCount()-1);row.setEnabled(!item.optBoolean("disabled"));row.setAlpha(row.isEnabled()?1f:.4f);
        }
    }
    private GradientDrawable linkControl(int color,float radius){
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(radius));return shape;
    }
    private Button linkAction(String label,int color,int fill){
        Button button=new Button(activity);button.setAllCaps(false);button.setText(label);button.setTextColor(color);
        button.setGravity(Gravity.CENTER);button.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        button.setPadding(dp(8),0,dp(8),0);
        button.setTextSize(15);button.setTypeface(null,Typeface.BOLD);button.setStateListAnimator(null);button.setBackgroundTintList(null);
        button.setBackground(new RippleDrawable(android.content.res.ColorStateList.valueOf(0x33888888),linkControl(fill,28),null));
        return button;
    }
    private void populateLink(){
        boolean dark=state.optBoolean("dark");
        rows.setPadding(dp(18),dp(18),dp(18),dp(16));
        TextView title=new TextView(activity);title.setText(state.optString("title","添加链接"));title.setTextColor(ink());
        title.setTextSize(19);title.setTypeface(null,Typeface.BOLD);rows.addView(title);
        linkInput=new EditText(activity);linkInput.setSingleLine(true);linkInput.setTextColor(ink());
        linkInput.setHintTextColor(dark?0xffb4b4bd:0xff66666c);linkInput.setHint("https://");linkInput.setTextSize(16);
        linkInput.setStateListAnimator(null);linkInput.setElevation(0);linkInput.setBackgroundTintList(null);
        linkInput.setBackground(linkControl(dark?0xff35353d:0xfff3f2f6,20));linkInput.setPadding(dp(13),dp(7),dp(13),dp(7));
        linkInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);
        linkInput.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        linkInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2048)});
        linkInput.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        linkInput.setText(state.optString("value"));
        LinearLayout.LayoutParams fieldParams=new LinearLayout.LayoutParams(-1,dp(48));fieldParams.topMargin=dp(15);rows.addView(linkInput,fieldParams);
        JSONArray items=state.optJSONArray("items");
        JSONObject item=items==null?null:items.optJSONObject(0);
        if(item==null)return;
        LinearLayout actions=new LinearLayout(activity);
        LinearLayout.LayoutParams actionsParams=new LinearLayout.LayoutParams(-1,-2);actionsParams.topMargin=dp(16);rows.addView(actions,actionsParams);
        int actionFill=activity.getColor(dark?R.color.easybook_accent_fill_dark:R.color.easybook_accent_fill_light);
        Button cancel=linkAction("取消",ink(),dark?0xff35353d:0xffeae9ee),save=linkAction(item.optString("label","添加"),Color.WHITE,actionFill);
        LinearLayout.LayoutParams cancelParams=new LinearLayout.LayoutParams(0,dp(46),1);cancelParams.setMarginEnd(dp(8));actions.addView(cancel,cancelParams);
        actions.addView(save,new LinearLayout.LayoutParams(0,dp(46),1));
        cancel.setOnClickListener(v->dismiss(false));
        Runnable submit=()->submitLink(item.optString("id"));
        save.setOnClickListener(v->submit.run());
        linkInput.setOnEditorActionListener((view,action,event)->{
            if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_DONE)return false;
            submit.run();return true;
        });
    }
    private void submitLink(String id){
        EditText field=linkInput;
        if(field==null||closing||!valid.getAsBoolean())return;
        String url=field.getText().toString().trim();
        String error="请输入有效的 HTTP 或 HTTPS 地址";
        if(!url.regionMatches(true,0,"https://",0,8)&&!url.regionMatches(true,0,"http://",0,7)){
            field.setError(error);
            return;
        }
        // Apply the Web form's URL constraint without changing its current value.
        web.evaluateJavascript("(()=>{const input=document.getElementById('linkUrl')?.cloneNode();"
            +"if(!input)return false;input.value="+JSONObject.quote(url)+";return input.validity.valid})()",result->{
            if(linkInput!=field||closing||!valid.getAsBoolean()||!url.equals(field.getText().toString().trim()))return;
            if("true".equals(result))command(id);else field.setError(error);
        });
    }
    public void dismiss(boolean immediate){
        if(shield==null||closing)return;closing=true;
        FrameLayout previous=shield;GlassSurface glass=surface;
        String command=pendingCommand,value=pendingValue;
        String draft=command==null&&linkInput!=null?JSONObject.quote(linkInput.getText().toString()):"null";
        Runnable done=()->{
            root.removeView(previous);
            if(shield==previous){shield=null;surface=null;closing=false;pendingCommand=null;linkInput=null;}
            paletteSwatches.clear();captureCurrent();
            if(oldFocus!=null&&oldFocus.isAttachedToWindow())oldFocus.requestFocus();
            if(valid.getAsBoolean()&&!renderingFailed){
                web.evaluateJavascript("document.getElementById('listMore').setAttribute('aria-expanded','false');window.easybookNativeGlassClosed&&window.easybookNativeGlassClosed("+(command!=null)+","+draft+")",null);
                if(command!=null)web.evaluateJavascript("window.easybookNativeGlassCommand&&window.easybookNativeGlassCommand("+JSONObject.quote(command)+","+JSONObject.quote(value==null?"":value)+")",null);
            }
        };
        glass.animate().cancel();if(immediate||!ValueAnimator.areAnimatorsEnabled())done.run();else glass.animate().alpha(0).scaleX(.96f).scaleY(.96f).setDuration(GlassMaterial.CLOSE_MS).withEndAction(done).start();
    }
    private static final class Icon extends View {
        private final Paint paint=new Paint(3);private final String id;private final boolean checked;
        private final Path symbol;
        Icon(Activity a,String id,boolean checked,int color){super(a);this.id=id;this.checked=checked;paint.setColor(color);paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.6f);paint.setStrokeCap(Paint.Cap.ROUND);paint.setStrokeJoin(Paint.Join.ROUND);setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            String data=switch(id){
                case "media" -> "M3.5 16 8 12l3.5 3 4-5 5 5";
                case "files" -> "M6 3h8l5 5v12a1 1 0 0 1-1 1H6a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1zM14 3v5h5M8.5 12h7M8.5 16h7";
                case "table" -> "M3 9h18M3 14.5h18M9 4v16M15 4v16";
                case "link" -> "m10 8 3-3a5 5 0 0 1 7 7l-3 3M14 16l-3 3a5 5 0 0 1-7-7l3-3M8 16l8-8";
                case "task" -> "m7 12 3 3 7-7";
                case "close" -> "M6 6l12 12M18 6 6 18";
                default -> null;
            };
            symbol=data==null?null:androidx.core.graphics.PathParser.createPathFromPathData(data);
        }
        @Override protected void onDraw(Canvas c){super.onDraw(c);c.save();c.scale(getWidth()/24f,getHeight()/24f);Path p=new Path();
            if(symbol!=null){
                if(id.equals("media")){c.drawRoundRect(3,4,21,20,3,3,paint);c.drawCircle(8,9,1.5f,paint);}
                else if(id.equals("table"))c.drawRoundRect(3,4,21,20,2,2,paint);
                else if(id.equals("task"))c.drawRoundRect(3,3,21,21,5,5,paint);
                c.drawPath(symbol,paint);
            }
            else if(id.equals("sort")||id.equals("back")){float x=id.equals("sort")?9:15;p.moveTo(x,5);p.lineTo(24-x,12);p.lineTo(x,19);c.drawPath(p,paint);}
            else if(id.equals("layout")){for(int i=0;i<3;i++){c.drawLine(8,5+i*7,21,5+i*7,paint);c.drawPoint(3,5+i*7,paint);}}
            else if(id.equals("select")||id.equals("checklist")||checked){if(id.equals("select"))c.drawCircle(12,12,9,paint);else if(id.equals("checklist"))c.drawRoundRect(3,3,21,21,5,5,paint);p.moveTo(7,12);p.lineTo(10,15);p.lineTo(18,7);c.drawPath(p,paint);}
            c.restore();
        }
    }
}

