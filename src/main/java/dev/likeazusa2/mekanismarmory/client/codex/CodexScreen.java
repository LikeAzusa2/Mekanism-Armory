package dev.likeazusa2.mekanismarmory.client.codex;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.math.Axis;
import dev.likeazusa2.mekanismarmory.MekanismArmory;
import dev.likeazusa2.mekanismarmory.common.codex.CodexIndex;
import dev.likeazusa2.mekanismarmory.common.codex.CodexPacket;
import dev.likeazusa2.mekanismarmory.common.omega.module.OmegaModule;
import java.util.*;
import java.util.function.Consumer;
import mekanism.client.gui.GuiUtils;
import mekanism.client.gui.element.GuiElement.ButtonBackground;
import mekanism.client.gui.element.GuiInnerScreen;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

public final class CodexScreen extends Screen {
    private static final int W=328, H=164, MINT=0xff55ff99, WHITE=0xffe4e8e6, GOLD=0xfff0b040,
          BLUE=0xff58c8ff, PURPLE=0xffb878ff, MUTED=0xff94a2a2;
    private static final String PREFIX="codex.mekanismarmory.";
    private static final float[] ZOOM={.75f,1,1.25f};
    private static final String[] TABS={"alloy_carburized","meka_rifle","radiant_infusing_factory",
          "corona_focusing_pole","meka_omega_helmet","event_horizon_substrate"};
    // Only the active player's view is remembered. Progress is always supplied by the server.
    private static final class View {
        int chapter=1;
        int[] zoom={1,1,1,1,1,1,1};
        float[] x=new float[7], y=new float[7];
    }
    private static final Map<Object,View> VIEWS=new WeakHashMap<>();
    public static Consumer<ItemStack> recipes;
    private final ItemStack spyglass=new ItemStack(net.minecraft.world.item.Items.SPYGLASS);
    private CodexPipeDiagram diagrams;
    private boolean showTip;
    private int example;
    private List<CodexDemo.Scene> demos=List.of();
    private boolean showingDemo;
    private final View view;
    private final Map<String,ItemStack> icons=new HashMap<>();
    private final Map<String,List<String>> variants=new HashMap<>();
    private final Set<String> found=new HashSet<>(), made=new HashSet<>(), tested=new HashSet<>(), unread=new HashSet<>();
    private final List<Hit> hits=new ArrayList<>();
    private record Hit(int x,int y,int w,int h,Runnable action) {
        boolean contains(double a,double b){return a>=x && b>=y && a<x+w && b<y+h;}
    }
    private static final int LIFT_MS=320, WAKE_MS=115;
    private final long started=Util.getMillis();
    private float closingProgress=1;
    private long time, pressed, changed, reveal, closing;
    private boolean arrived, fullLoad, inspecting;
    private CompoundTag machine = new CompoundTag();
    private String recent = "";
    private int stage, clue = -1, prologue, choice = -1;
    private int signal, mx, my, touchX, touchY, page, pages, variant, matchesPage;
    private float scale, left, top, rotation;
    private boolean browse, panning, rotating, rejected, seeking, watching, moving, leaving;
    private EditBox search;
    private String query="";
    private Component tip;
    private CodexEntry entry;
    private CodexBlueprint blueprint;
    private CompoundTag live=new CompoundTag();
    private final CodexRecipes book=new CodexRecipes();
    private ItemStack recipeStack=ItemStack.EMPTY;
    private List<String> selected=List.of();
    private final List<CodexEntry> results=new ArrayList<>();
    private final Map<String,String> matchedItem=new HashMap<>();
    private static final String TUNER="pipeline_tuner", PIPES="ch3_pipes";
    private static final String[] TOPICS={"hide","buffer","copy","area","undo","ports","round","filter"};
    private static final int PRODUCTS=-2, CONTENTS=-1;
    private int tutorial=PRODUCTS, matchedTopic=CONTENTS;

    private CodexScreen(CompoundTag tag) {
        super(Component.translatable(PREFIX+"gui.title"));
        view=VIEWS.computeIfAbsent(Minecraft.getInstance().getConnection(), k->new View());
        for (var key:BuiltInRegistries.ITEM.keySet()) {
            if (!key.getNamespace().equals(MekanismArmory.MOD_ID)) continue;
            String path=key.getPath(), id=CodexIndex.node(path);
            if (!id.isEmpty()) variants.computeIfAbsent(id,k->new ArrayList<>()).add(path);
        }
        update(tag);
    }

    public static void receive(String action,String node,CompoundTag state) {
        var mc=Minecraft.getInstance();
        if (mc.player==null) return;
        if ("open".equals(action)) {
            CodexScreen gui=new CodexScreen(state);
            mc.setScreen(gui);
            for(var n:CodexEntry.ALL) if(n.id().equals(node) && gui.allowed(n)) gui.open(n,state.getString("target"));
            gui.sound(1.25f);
        } else if(mc.screen instanceof CodexScreen gui) {
            if ("check".equals(action)) gui.live=state;
            else if ("sync".equals(action)) gui.update(state);
        }
    }

    private static void read(CompoundTag tag,String key,Set<String> set) {
        set.clear();
        for(Tag v:tag.getList(key,Tag.TAG_STRING)) set.add(v.getAsString());
    }
    private void update(CompoundTag tag) {
        read(tag,"discoveries",found);read(tag,"made",made);read(tag,"verified",tested);read(tag,"unread",unread);
        signal=tag.getInt("signal");
        browse=tag.getBoolean("browse");
        arrived=tag.getBoolean("arrived");
        fullLoad=tag.getBoolean("fullLoad");
        recent=tag.getString("recent");
        machine=tag.getCompound("machine");
        if (!arrived && view.chapter==6) view.chapter=1;
        cached="";
        if(clue>=0 && clue>lastClue())clue=lastClue();
        if (tag.getBoolean("reveal") && reveal==0) reveal=Util.getMillis();
        if(seeking) filter();
    }
    @Override protected void init() {
        wrapped.clear();cached="";
        diagrams=new CodexPipeDiagram(font,this::icon);
        scale=Math.min(width/510f,height/330f);
        left=(width-W*scale)/2;top=(height-H*scale)/2+height*.034f;
        search=new EditBox(font,9,25,307,15,Component.translatable(PREFIX+"gui.search_hint"));
        search.setMaxLength(60);
        search.setHint(Component.translatable(PREFIX+"gui.search_hint"));
        search.setValue(query);
        search.setResponder(s->{query=s;filter();});
        search.setFocused(seeking);
    }
    private void filter(){
        results.clear();matchedItem.clear();matchesPage=0;matchedTopic=CONTENTS;
        String q=query.strip().toLowerCase(Locale.ROOT);
        for(var n:CodexEntry.ALL) {
            if(!allowed(n))continue;
            for(String path:variants.getOrDefault(n.id(),List.of())){
                if(icon(path).getHoverName().getString().toLowerCase(Locale.ROOT).contains(q)||path.contains(q)){
                    if(!q.isEmpty())matchedItem.put(n.id(),path);
                    break;
                }
            }
            if(n.id().equals(PIPES) && !q.isEmpty() && !matchedItem.containsKey(PIPES)){
                // Prefer a topic title over a passing mention in another example.
                for(int i=0;i<TOPICS.length;i++){
                    if(topic(i,"title").toLowerCase(Locale.ROOT).contains(q)){matchedTopic=i;break;}
                    if(matchedTopic==CONTENTS && (topic(i,"steps").toLowerCase(Locale.ROOT).contains(q)
                          || topic(i,"tip").toLowerCase(Locale.ROOT).contains(q)))matchedTopic=i;
                }
                if(matchedTopic>=0)matchedItem.put(PIPES,TUNER);
            }
            if(matchedItem.containsKey(n.id()) || List.of("name","idea","plan","note","log","result","lead").stream()
                  .anyMatch(part->n.text(part).toLowerCase(Locale.ROOT).contains(q))) results.add(n);
        }
    }
    private boolean allowed(CodexEntry n) {
        if(n.chapter()==6)return arrived && found.contains(n.id());
        return browse || found.contains(n.id()) || n.links().isEmpty() || n.links().stream().anyMatch(found::contains);
    }

    private boolean visible(CodexEntry n) {
        return n.chapter()!=6 || arrived && found.contains(n.id());
    }

    private void follow(String id) {
        if(id.equals("signal")) {
            if(signal>0)openClues();
            else follow("ch4_condenser");
            return;
        }
        for(var n:CodexEntry.ALL)if(n.id().equals(id)&&visible(n)){
            showEntry(n,"");
            return;
        }
    }

    private ItemStack icon(String path) {
        return icons.computeIfAbsent(path,p->new ItemStack(BuiltInRegistries.ITEM.get(MekanismArmory.id(p))));
    }
    private String tr(String key,Object... args){return I18n.get(PREFIX+key,args);}
    private String ui(String key){return tr("ui."+key);}
    private void sound(float pitch){
        Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK.value(),pitch,.32f));
    }
    private void watch(boolean active){
        if(active==watching)return;
        watching=active;
        CodexPacket.send(active?"watch":"unwatch","");
    }
    private void home(int chapter) {
        watch(false);
        entry=null;blueprint=null;recipeStack=ItemStack.EMPTY;
        panning=rotating=moving=inspecting=false;
        wire=prologue=0;
        tutorial=PRODUCTS;
        example=0;showTip=false;
        clue=choice=-1;
        cached="";
        view.chapter=chapter;changed=Util.getMillis();page=0;
        seeking=false;search.setFocused(false);
    }
    private void open(CodexEntry n,String target){
        if(!allowed(n)){rejected=true;sound(.58f);return;}
        showEntry(n,target);
    }
    private void showEntry(CodexEntry n,String target){
        boolean fromSearch=seeking;
        home(n.chapter());
        if(n.id().equals(PIPES) && (target.isEmpty() || target.equals(TUNER))){
            tutorial=fromSearch?matchedTopic:CONTENTS;
        }
        stage=n.id().equals("ch1_intro")?2:tested.contains(n.id())?3:made.contains(n.id())||n.chapter()==6||!target.isEmpty()?2:found.contains(n.id())?1:0;
        inspecting=n.id().equals(machine.getString("node")) && !target.isEmpty();
        if(inspecting || target.equals(TUNER))stage=2;
        entry=n;rotation=0;
        demos=CodexDemo.scenes(n.id());
        showingDemo=false;
        if(!browse&&found.contains(n.id())&&unread.remove(n.id())) CodexPacket.send("read",n.id());
        if(n.view().equals("MULTIBLOCK"))blueprint=new CodexBlueprint(n.id(),target,this::recipe);
        watch(n.view().equals("CHECKLIST"));
        List<String> all=new ArrayList<>(variants.getOrDefault(n.id(),List.of()));
        all.sort(Comparator.comparingInt((String path)->switch(path.split("_",2)[0]){
            case "radiant" -> 0; case "resonant" -> 1; case "phase" -> 2; case "singularity" -> 3; default -> 4;
        }).thenComparing(Comparator.naturalOrder()));all.remove(n.icon());all.addFirst(n.icon());
        selected=all;variant=Math.max(0,all.indexOf(target));
    }
    private void recipe(ItemStack stack){
        if(stack.isEmpty())return;
        if(recipes!=null){
            leaving=true;
            try{recipes.accept(stack);}finally{leaving=false;}
        }else recipeStack=stack;
    }
    private void back(){
        if(!recipeStack.isEmpty())recipeStack=ItemStack.EMPTY;
        else if(tutorial>=0)selectTopic(CONTENTS);
        else if(entry!=null||seeking||clue>=0||prologue!=0)home(view.chapter);
        else onClose();
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void onClose(){
        if(closing==0){closing=Util.getMillis();closingProgress=Math.min(1,(closing-started)/(float)LIFT_MS);sound(.78f);}
    }
    @Override public void tick(){
        if(closing!=0 && Util.getMillis()-closing>=250) super.onClose();
    }
    @Override public void removed(){
        if(!leaving && minecraft.getConnection()!=null) CodexPacket.send("close","");
    }

    private void bind(int x,int y,int w,int h,String hint,Runnable action) {
        Hit hit=new Hit(x,y,w,h,action);
        hits.add(hit);
        if(hit.contains(mx,my) && hint!=null)tip=Component.literal(hint);
    }
    private void label(GuiGraphics g,String msg,int x,int y,int max,int color){
        if(font.width(msg)>max)msg=font.plainSubstrByWidth(msg,max-6)+"…";
        g.drawString(font,msg,x,y,color,false);
    }
    private void button(GuiGraphics g,int x,int y,int w,int h,String text,String hint,Runnable action){
        bind(x,y,w,h,hint,action);
        boolean over=hits.getLast().contains(mx,my);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        GuiUtils.blitNineSlicedSized(g,ButtonBackground.DEFAULT.getTexture(),x,y,w,h,20,4,200,20,0,over?40:20,200,60);
        if(!text.isEmpty()){
            String caption=font.width(text)>w-4?font.plainSubstrByWidth(text,w-9)+"…":text;
            g.drawString(font,caption,x+(w-font.width(caption))/2,y+(h-8)/2,over?0xffffffab:WHITE,true);
        }
    }
    private void tabs(GuiGraphics g) {
        for(int i=1;i<=(arrived?6:5);i++){
            int ch=i,y=i==6?H-19:(i-1)*23;
            button(g,-40,y,22,21,"",tr("chapter.ch"+i),()->home(ch));
            g.renderItem(icon(TABS[i-1]),-37,y+2);
            if(ch==view.chapter && clue<0)g.fill(-38,y+18,-20,y+20,ch==6?PURPLE:MINT);
            for(var n:CodexEntry.ALL)if(n.chapter()==ch && unread.contains(n.id()) && visible(n)){
                g.fill(-23,y+2,-20,y+5,MINT);
                break;
            }
        }
        if(signal>0){
            int y=116;
            button(g,-40,y,22,21,"",ui("stray"),this::openClues);
            for(int i=0;i<8;i++){
                int h=1+(int)(Math.abs(Math.sin(i*1.28+time*.003))*((i==3||i==5)?6:3));
                g.fill(-37+i*2,y+10-h,-36+i*2,y+11+h,PURPLE);
            }
            if(clue>=0)g.fill(-38,y+18,-20,y+20,PURPLE);
        }
        button(g,346,0,22,21,"",ui("find"),()->{
            boolean next=!seeking;
            home(view.chapter);seeking=next;search.setFocused(next);filter();
        });
        g.renderItem(spyglass,349,2);
        button(g,346,23,22,21,browse?"✓":"?",ui("browse"),()->{
            browse=!browse;
            CodexPacket.send(browse?"browse_on":"browse_off","");
            if(!browse&&entry!=null&&!allowed(entry))home(view.chapter);
            if(seeking)filter();
        });
        if(browse)g.fill(348,41,366,43,MINT);
        button(g,346,46,22,21,CodexHands.compact()?"+":"−",ui("flat"),CodexHands::toggleCompact);
        button(g,346,H-20,22,20,"×",ui("close"),this::onClose);
    }
    @Override public void render(GuiGraphics g,int mouseX,int mouseY,float partial){
        time=Util.getMillis();
        float f=Mth.clamp(closing!=0?closingProgress-(time-closing)/250f:(time-started)/(float)LIFT_MS,0,1);
        float open=f*f*(3-2*f);
        float wake=Mth.clamp((time-started-LIFT_MS)/(float)WAKE_MS,0,1);
        float aspect=(float)width/height;
        // Match the hand pass at the vanilla hand FOV, then lift, level and bring it closer.
        float size=Math.min(1,aspect/1.3F);
        boolean single=!minecraft.player.getOffhandItem().isEmpty();
        float focal=height/(2F*.695F*.70021F);
        float initialScale=focal*size*(single?.405F:.536F)*88F/(96F*W);
        float centerX=width*.5F;
        if(single){
            boolean main=minecraft.player.getMainHandItem().is(dev.likeazusa2.mekanismarmory.common.registry.ArmoryItems.FIELD_CODEX.get());
            centerX+=(main==(minecraft.player.getMainArm()==net.minecraft.world.entity.HumanoidArm.RIGHT)?1:-1)*.255F*size*focal;
        }
        float zoom=Mth.lerp(open,initialScale,scale);
        float ox=Mth.lerp(open,centerX-W*initialScale*.5F,left);
        float oy=Mth.lerp(open,height*.5F+.219F*focal-H*initialScale*.5F,top);
        mx=(int)Math.floor((mouseX-left)/scale);my=(int)Math.floor((mouseY-top)/scale);
        hits.clear();tip=null;
        g.pose().pushPose();
        g.pose().translate(0,0,-220);g.fill(0,0,width,height,((int)(96*open))<<24);g.pose().popPose();
        g.pose().pushPose();
        g.pose().translate(ox,oy,0);g.pose().scale(zoom,zoom,1);
        CodexHands.tablet(g,0,0,W,H,open);
        if(f<1 || closing!=0){
            CodexHands.arms(g,0,0,W,H,mx,my,open,false,false);
            g.pose().popPose();
            return;
        }
        GuiUtils.renderBackgroundTexture(g,GuiInnerScreen.SCREEN,32,32,0,0,W,H,256,256);
        tabs(g);
        if(seeking)searchPage(g,partial);
        else if(clue>=0)clues(g);
        else if(prologue>0)reasoning(g);
        else if(entry==null)map(g);
        else journal(g);
        effects(g,wake);
        g.flush();
        CodexHands.arms(g,0,0,W,H,mx,my,open,tip!=null,moving);
        g.pose().popPose();
        if(tip!=null && wake==1){
            g.pose().pushPose();g.pose().translate(0,0,370);
            g.renderTooltip(font,font.split(tip,Math.min(224,width-24)),mouseX,mouseY);
            g.pose().popPose();
        }
    }

    private void effects(GuiGraphics g,float open) {
        if(open<1){
            int edge=(int)((1-open)*W*.5f);
            g.fill(0,0,edge,H,0xff0c1011);g.fill(W-edge,0,W,H,0xff0c1011);
            g.vLine(edge,0,H,MINT);g.vLine(W-edge,0,H,MINT);
        }
        if(time-changed<120)g.hLine(1,W-1,(int)((time-changed)*H/120),0x8061f4ce);
        if(time-reveal<1200){
            g.fill(0,58,W,105,0xeb111519);
            for(int i=0;i<12;i++){
                int x=(int)((time/45*73+i*98)%298);
                g.hLine(x,x+28,60+(i*13)%42,i%2==0?0x6658c8ff:0x77b878ff);
            }
            g.drawCenteredString(font,tr("toast.secret_1"),W/2,70,BLUE);
            if(time-reveal>530)g.drawCenteredString(font,tr("toast.secret_2"),W/2,86,PURPLE);
        }
        if(open<1 || CodexHands.compact())return;
        int color=rejected?0xffff8258:(view.chapter==6||clue>=0)?PURPLE:MINT;
        if(tip!=null && !moving)ring(g,mx,my,4,color);
        if(time-pressed<240){
            int r=2+(int)((time-pressed)/20);
            ring(g,touchX,touchY,r,color);
            if(r>5)ring(g,touchX,touchY,r-4,color);
            for(int i=-1;i<=1;i+=2)for(int j=-1;j<=1;j+=2)
                g.fill(touchX+i*r,touchY+j*r,touchX+i*r+1,touchY+j*r+1,color);
        }
        if(moving)line(g,touchX,touchY,mx,my,0x8888ffe0,1);
    }
    private static void ring(GuiGraphics g,int x,int y,int r,int color) {
        for(int i=0;i<r;i++){
            int j=Math.round((float)Math.sqrt(r*r-i*i));
            g.fill(x+i,y-j,x+i+1,y-j+1,color);g.fill(x+j,y+i,x+j+1,y+i+1,color);
            g.fill(x-i,y+j,x-i+1,y+j+1,color);g.fill(x-j,y-i,x-j+1,y-i+1,color);
        }
    }
    private static void line(GuiGraphics g,int x,int y,int u,int v,int color,int step) {
        int end=Math.max(Math.abs(u-x),Math.abs(v-y));
        if(end==0)return;
        if(step==1 && (x==u||y==v)){g.fill(Math.min(x,u),Math.min(y,v),Math.max(x,u)+1,Math.max(y,v)+1,color);return;}
        for(int i=0;i<end;i+=step){
            int a=x+(u-x)*i/end,b=y+(v-y)*i/end;
            g.fill(a,b,a+(step>3&&x!=u?3:1),b+(step>3&&y!=v?3:1),color);
        }
    }
    private int px(CodexEntry n){return Math.round(164+view.x[n.chapter()]+(n.x()-3)*42*ZOOM[view.zoom[n.chapter()]]);}
    private int py(CodexEntry n){return Math.round(82+view.y[n.chapter()]+(n.y()-1)*42*ZOOM[view.zoom[n.chapter()]]);}
    private void clip(GuiGraphics g,int x,int y,int w,int h){
        g.enableScissor(Math.round(left+x*scale),Math.round(top+y*scale),Math.round(left+(x+w)*scale),Math.round(top+(y+h)*scale));
    }
    private void map(GuiGraphics g){
        int ch=view.chapter;
        int tint=ch==6?PURPLE:MINT;
        label(g,"Ω  /  "+tr("chapter.ch"+ch),7,6,195,tint);
        if(browse)label(g,ui("browse"),180,6,60,BLUE);
        long count=CodexEntry.ALL.stream().filter(n->n.chapter()==ch&&found.contains(n.id())).count();
        long total=CodexEntry.ALL.stream().filter(n->n.chapter()==ch).count();
        String status=tr("gui.progress",count,total);
        label(g,status,W-font.width(status)-7,6,125,WHITE);
        g.fill(2,18,326,146,0xff101619);
        clip(g,2,18,324,128);
        for(int i=(int)view.x[ch]%14;i<W;i+=14)g.vLine(i,18,146,0xff1a2529);
        for(int i=26+(int)view.y[ch]%14;i<146;i+=14)g.hLine(2,325,i,0xff1a2529);
        for(var n:CodexEntry.ALL)if(n.chapter()==ch){
            for(String prev:n.links())for(var a:CodexEntry.ALL)if(a.id().equals(prev)){
                int x=px(a),y=py(a),u=px(n),v=py(n),mid=(x+u)/2;
                boolean known=allowed(a)&&allowed(n);
                int color=known?n.color()|0xff000000:0xff48535a;
                int step=!known || ch==6?5:n.id().equals("ch2_pistol")||ch==5?3:
                      n.id().equals("ch3_factories") || n.id().equals("ch3_storage") || n.id().equals("ch4_lunar")&&a.x()==4?1:5;
                if(x==u)line(g,x,y,u,v,color,step);
                else {
                    line(g,x,y,mid,y,color,step);line(g,mid,y,mid,v,color,step);line(g,mid,v,u,v,color,step);
                }
            }
        }
        for(var n:CodexEntry.ALL)if(n.chapter()==ch){
            int x=px(n),y=py(n);
            if(x<-20||x>348||y<0||y>164)continue;
            boolean pulse=n.shape().equals("PULSE"), unlocked=found.contains(n.id()), known=allowed(n);
            boolean near=known;
            int r=Math.round((pulse?15:13)*ZOOM[view.zoom[ch]]);
            boolean complete=tested.contains(n.id());
            int c=complete||made.contains(n.id())?MINT:unlocked?BLUE:known?WHITE:0xff4a5758;
            int cut=n.shape().equals("SQ")?0:4;
            for(int i=0;i<2;i++){
                int size=r-i,col=i==0?c:known?0xff374247:0xff1c2428;
                g.fill(x-size,y-size+cut,x+size,y+size-cut,col);
                for(int j=0;j<cut;j++){
                    g.hLine(x-size+cut-j,x+size-cut+j-1,y-size+j,col);
                    g.hLine(x-size+cut-j,x+size-cut+j-1,y+size-j-1,col);
                }
            }
            if(known&&!unlocked){
                for(int d=-r+5;d<r-4;d+=4){
                    g.fill(x+d,y-r,x+d+2,y-r+1,0xff101619);
                    g.fill(x+d,y+r-1,x+d+2,y+r,0xff101619);
                }
            }
            if(complete)g.fill(x-r+3,y+r-5,x+r-3,y+r-3,MINT);
            if(pulse&&known)g.renderOutline(x-r+3,y-r+3,2*r-6,2*r-6,(c&0xffffff)|((int)(151+70*Math.sin(time*.003))<<24));
            if(near)g.renderItem(icon(n.icon()),x-8,y-8);
            else g.drawCenteredString(font,"?",x,y-4,MUTED);
            if(unread.contains(n.id())&&time%1100<820)g.fill(x+r-3,y-r,x+r,y-r+3,MINT);
            int minX=Math.max(2,x-r), minY=Math.max(18,y-r);
            int maxX=Math.min(326,x+r), maxY=Math.min(146,y+r);
            if(maxX>minX&&maxY>minY){
                String hint=near?n.text("name")+" · "+ui("step"+(complete?3:made.contains(n.id())?2:unlocked?1:0)):ui("previous");
                bind(minX,minY,maxX-minX,maxY-minY,hint,()->open(n,""));
            }
        }
        g.disableScissor();
        button(g,5,148,51,14,tr("gui.center"),null,()->{view.x[ch]=view.y[ch]=0;view.zoom[ch]=1;});
        button(g,58,148,16,14,"−",null,()->zoom(-1));
        g.drawCenteredString(font,(int)(ZOOM[view.zoom[ch]]*100)+"%",94,151,WHITE);
        button(g,114,148,16,14,"+",null,()->zoom(1));
        button(g,135,148,66,14,ui("deduce"),ui("case"+ch),()->{prologue=ch;choice=-1;});
        CodexEntry jump=null;
        for(var n:CodexEntry.ALL)if(visible(n)&&unread.contains(n.id())){
            if(jump==null||n.chapter()==ch)jump=n;
            if(n.id().equals(recent)){jump=n;break;}
        }
        if(jump==null)for(var n:CodexEntry.ALL)if(n.chapter()==ch&&allowed(n)&&!tested.contains(n.id())){jump=n;break;}
        if(jump!=null){
            var target=jump;
            String title=target.text("name");
            button(g,205,148,118,14,(unread.contains(target.id())?"● ":"→ ")+title,title,()->open(target,""));
        }else label(g,browse?tr("gui.browse_on"):ui("move"),205,151,117,MUTED);
    }
    private void zoom(int step){
        int ch=view.chapter;
        int next=Mth.clamp(view.zoom[ch]+step,0,2);
        float ratio=ZOOM[next]/ZOOM[view.zoom[ch]];
        view.x[ch]*=ratio;view.y[ch]*=ratio;view.zoom[ch]=next;
        constrain();
    }
    private void constrain(){
        int ch=view.chapter;
        view.x[ch]=Mth.clamp(view.x[ch],-132,132);
        view.y[ch]=Mth.clamp(view.y[ch],-52,52);
    }
    // These pages are derived from server observations. Turning a page never advances the signal.
    private int lastClue() {
        if(arrived)return 6;
        if(signal>=4)return 5;
        if(signal>=3)return found.contains("ch5_full_kit")?4:3;
        if(fullLoad)return 2;
        return signal-1;
    }

    private void openClues(){
        home(view.chapter);
        clue=lastClue();
        watch(clue>=1);
    }

    private void clues(GuiGraphics g){
        String k="echo"+clue;
        label(g,ui("stray"),8,7,147,PURPLE);
        g.fill(161,4,163,160,0xff444c4c);
        label(g,ui(k+"title"),8,22,149,BLUE);
        textBlock(g,ui(k),8,36,148,10,WHITE);
        button(g,7,145,60,14,ui("backMap"),null,this::back);
        pager(g,74,145,clue,lastClue()+1,i->{clue=i;recipeStack=ItemStack.EMPTY;});
        if(clue==5){
            if(!recipeStack.isEmpty()){
                label(g,recipeStack.getHoverName().getString(),170,9,148,MINT);
                drawRecipe(g,recipeStack,38);
                button(g,199,137,94,16,ui("back"),null,()->recipeStack=ItemStack.EMPTY);
            }else checklist(g);
            return;
        }
        String dest=switch(clue){
            case 0,1,2 -> "ch4_lunar";
            case 3 -> "ch5_omega_suit";
            case 4 -> "ch5_full_kit";
            default -> "ch6_outpost";
        };
        label(g,ui("test"),171,8,147,GOLD);
        textBlock(g,ui(k+"try"),171,24,146,8,WHITE);
        if((clue==1||clue==2)&&live.contains("parallel")&&live.getInt("parallel")>=0){
            label(g,live.getInt("parallel")+" / 100     "+live.getInt("streak")/20+" / 30 s",171,109,147,BLUE);
            g.fill(171,121,317,124,0xff394042);
            g.fill(171,121,171+Math.min(146,live.getInt("streak")*146/600),124,PURPLE);
        }
        button(g,170,139,148,16,"→ "+tr(dest+".name"),null,()->follow(dest));
    }

    private void reasoning(GuiGraphics g) {
        String k="case"+prologue;
        label(g,tr("chapter.ch"+prologue)+" / "+ui("deduce"),8,7,310,MINT);
        g.fill(7,19,321,20,0xff447569);
        textBlock(g,ui(k),9,26,308,4,WHITE);
        for(int i=0;i<2;i++){
            int index=i;
            String answer=ui(k+i);
            button(g,8+158*i,69,153,17,answer,answer,()->choice=index);
        }
        if(choice>=0){
            textBlock(g,ui(k+"why"+choice),9,94,307,4,choice==CodexEntry.answer(prologue)?MINT:GOLD);
        }
        button(g,7,141,70,16,ui("backMap"),null,this::back);
        if(choice==CodexEntry.answer(prologue)){
            String id=CodexEntry.focus(prologue);
            button(g,168,141,151,16,"→ "+tr(id+".name"),null,()->follow(id));
        }
    }

    private void searchPage(GuiGraphics g,float dt){
        label(g,tr("gui.search_hint"),9,8,260,MINT);
        search.render(g,mx,my,dt);
        if(results.isEmpty())label(g,tr("gui.search_empty"),10,53,308,MUTED);
        for(int i=0;i<5&&matchesPage*5+i<results.size();i++){
            var n=results.get(matchesPage*5+i);
            int y=43+i*20;
            String path=matchedItem.getOrDefault(n.id(),n.icon());
            String name=icon(path).getHoverName().getString();
            bind(8,y,312,20,name,()->open(n,path));
            g.fill(8,y,320,y+19,hits.getLast().contains(mx,my)?0xff324744:0xff21292c);
            g.renderItem(icon(path),11,y+1);
            label(g,n.text("name"),32,y+5,161,WHITE);
            label(g,name,195,y+5,121,MINT);
        }
        button(g,8,146,78,15,ui("backMap"),null,this::back);
        pager(g,200,146,matchesPage,Math.max(1,(results.size()+4)/5),i->matchesPage=i);
    }
    private void pager(GuiGraphics g,int x,int y,int current,int max,java.util.function.IntConsumer select){
        if(max<=1)return;
        button(g,x,y,16,14,"<",null,()->select.accept(Math.floorMod(current-1,max)));
        g.drawCenteredString(font,(current+1)+"/"+max,x+42,y+3,WHITE);
        button(g,x+68,y,16,14,">",null,()->select.accept((current+1)%max));
    }

    private record Row(net.minecraft.util.FormattedCharSequence text,int color) {}
    private final List<Row> rows=new ArrayList<>();
    private String cached="";
    private record Wrapped(String text,int width) {}
    private final Map<Wrapped,List<net.minecraft.util.FormattedCharSequence>> wrapped=new HashMap<>();
    private List<net.minecraft.util.FormattedCharSequence> lines(String text,int width){
        return wrapped.computeIfAbsent(new Wrapped(text,width),k->{
            if(!minecraft.options.languageCode.equals("zh_cn"))return font.split(Component.literal(text),width);
            // Keep closing punctuation with the preceding character in narrow journal columns.
            var result=new ArrayList<net.minecraft.util.FormattedCharSequence>();
            for(String part:text.split("\n",-1)){
                while(font.width(part)>width){
                    int end=font.plainSubstrByWidth(part,width).length();
                    if(end==0||end>=part.length())break;
                    while(end>1&&("，。！？、：；」』）”".indexOf(part.charAt(end))>=0
                          ||"「『（“".indexOf(part.charAt(end-1))>=0))end--;
                    result.add(Component.literal(part.substring(0,end)).getVisualOrderText());
                    part=part.substring(end).stripLeading();
                }
                result.add(Component.literal(part).getVisualOrderText());
            }
            return result;
        });
    }

    private void paragraph(String value,int color){
        for(var line:lines(value,146))rows.add(new Row(line,color));
    }

    private void selectStage(int next) {
        stage=next;
        showingDemo=false;
        page=0;
        cached="";
    }

    private void journal(GuiGraphics g){
        String id=entry.id();
        String target=selected.get(variant);
        boolean built=made.contains(id), done=tested.contains(id);
        String name=entry.text("name");
        label(g,name,8,7,148,MINT);
        if(mx<161&&my<20)tip=Component.literal(name);
        g.fill(161,4,163,160,0xff444c4c);
        for(int i=0;i<4;i++){
            int s=i,x=6+i*38;
            if(i==3&&!done) {
                label(g,ui("step3"),x+4,23,33,MUTED);
                if(mx>=x&&mx<x+37&&my>=19&&my<34)tip=Component.literal(entry.text("verify"));
            }else button(g,x,19,37,14,ui("step"+i),ui("help"+i),()->selectStage(s));
            if(stage==i)g.fill(x+2,32,x+35,34,i==3?GOLD:MINT);
        }
        if(cached.isEmpty()){
            rows.clear();
            cached=id;
            switch(stage){
                case 0 -> paragraph(entry.text("idea"),WHITE);
                case 1 -> {
                    paragraph(ui("prepare"),GOLD);
                    paragraph(entry.text("plan"),WHITE);
                    if(id.equals("ch3_factories")||id.equals("ch3_pipes")||id.equals("ch3_storage")){
                        paragraph(ui("tech"),GOLD);
                        paragraph(ui("tiers"),BLUE);
                    }
                }
                case 2 -> {
                    paragraph(tr("gui.os_note"),GOLD);
                    paragraph(tutorial>=0?topic(tutorial,"tip"):entry.text("note"),WHITE);
                    if(tutorial<0 && (built||done||entry.chapter()==6||id.equals("ch1_intro"))&&!(inspecting&&machine.getString("status").equals("unformed"))){
                        paragraph(ui("field"),GOLD);
                        paragraph(entry.text("log"),0xffd5e2da);
                    }
                }
                case 3 -> {
                    paragraph(entry.text("result"),WHITE);
                    paragraph(ui("thought"),GOLD);
                    paragraph(entry.text("lead"),BLUE);
                    if(id.equals("ch6_signal")&&signal==5)paragraph(ui("signal5"),PURPLE);
                }
            }
        }
        pages=Math.max(1,(rows.size()+8)/9);page=Math.min(page,pages-1);
        boolean hasDiagram=tutorial>=0 && stage==2;
        if(stage==2 && showingDemo) demo(g);
        else if(hasDiagram && !showTip) diagram(g);
        else for(int i=0;i<9&&i+page*9<rows.size();i++){
            var row=rows.get(i+page*9);
            int y=38+i*10;
            if(row.color==GOLD){g.fill(6,y-1,157,y+9,0xff282e2a);g.fill(6,y-1,8,y+9,GOLD);}
            g.drawString(font,row.text,10,y,row.color,false);
        }
        boolean multi=blueprint!=null&&recipeStack.isEmpty();
        int width=multi?80:150;
        if(stage<2)button(g,7,130,width,14,"→ "+ui("step"+(stage+1)),ui("help"+(stage+1)),()->selectStage(stage+1));
        else {
            String dest=entry.next();
            if(dest.equals("signal")&&signal==0)dest="ch4_condenser";
            if(dest.equals("ch6_signal")&&!found.contains(dest))dest="ch6_outpost";
            if(dest.equals("ch6_outpost")&&id.equals(dest))dest="ch6_dimension";
            String to=dest;
            String next=dest.equals("signal")?ui("stray"):tr(dest+".name");
            button(g,7,130,width,14,"→ "+next,ui("next")+" · "+next,()->follow(to));
        }
        if(multi)button(g,89,130,68,14,ui(inspecting?"blueprint":"inspect"),null,()->{inspecting=!inspecting;cached="";page=0;});
        button(g,7,146,60,14,ui("backMap"),null,()->home(view.chapter));
        if(stage==2 && !demos.isEmpty()){
            boolean paged=!showingDemo && pages>1;
            button(g,73,146,paged?48:84,14,CodexPipeDiagram.text(showingDemo?"tips":"diagram"),null,()->{
                showingDemo=!showingDemo;
                if(showingDemo)selectDemo(example);
            });
            if(paged){
                button(g,123,146,16,14,"<",null,()->page=Math.floorMod(page-1,pages));
                button(g,141,146,16,14,">",null,()->page=(page+1)%pages);
            }
        }else if(hasDiagram){
            button(g,73,146,84,14,CodexPipeDiagram.text(showTip?"diagram":"tips"),null,()->showTip=!showTip);
        }else pager(g,73,146,page,pages,i->{page=i;changed=time;});
        if(!recipeStack.isEmpty()){
            label(g,recipeStack.getHoverName().getString(),170,9,148,MINT);
            drawRecipe(g,recipeStack,38);
            button(g,199,137,94,16,ui("back"),null,()->recipeStack=ItemStack.EMPTY);
        }else if(multi&&inspecting)inspection(g,id);
        else if(blueprint!=null){
            blueprint.render(g,166,7,158,150,mx,my);
            if(blueprint.tooltip()!=null)tip=blueprint.tooltip();
        }else if(watching) checklist(g);
        else if(tutorial!=PRODUCTS) tunerGuide(g);
        else if(id.equals("ch3_wireless")) wireless(g);
        else product(g,target);
    }
    private void inspection(GuiGraphics g,String id) {
        label(g,ui("inspect"),170,8,148,MINT);
        if(!id.equals(machine.getString("node"))){
            textBlock(g,ui("scan"),170,31,148,10,WHITE);
            return;
        }
        String status=machine.getString("status");
        boolean formed=!status.equals("unformed");
        String msg=formed?I18n.get("multiblock.mekanismarmory.status."+status):ui("unformed");
        label(g,msg,170,23,148,machine.getBoolean("running")?MINT:GOLD);
        if(!formed){
            textBlock(g,ui("fix_unformed"),170,41,148,6,WHITE);
            button(g,170,114,145,16,ui("blueprint"),ui("fix_formed"),()->{selectStage(1);inspecting=false;});
            return;
        }
        int y=38;
        for(String test:List.of("formed","outputPort","fuel","power","enabled","running")){
            if(!test.equals("formed") && !machine.contains(test))continue;
            boolean ok=test.equals("formed")||machine.getBoolean(test);
            String help=ui("fix_"+test);
            label(g,(ok?"✓ ":"- ")+ui(test),170,y,148,ok?MINT:MUTED);
            bind(168,y-1,150,11,help,()->{selectStage(test.equals("formed")?1:2);inspecting=false;});
            y+=11;
        }
        if(machine.contains("parallel"))label(g,ui("load")+" "+machine.getInt("parallel")+" / 100",170,y,148,BLUE);
        textBlock(g,ui("fix_"+status),170,116,148,4,WHITE);
    }

    private void checklist(GuiGraphics g){
        label(g,tr("gui.checklist"),170,7,148,MINT);
        int[] charge=live.getIntArray("charge"),mods=live.getIntArray("modules");
        String[] pieces={"helmet","bodyarmor","leggings","boots"};
        for(int i=0;i<4;i++){
            int x=169+i*39,v=charge.length==4?charge[i]:-1;
            String part="meka_omega_"+pieces[i];
            g.renderItem(icon(part),x+7,20);
            bind(x,19,32,29,icon(part).getHoverName().getString(),()->recipe(icon(part)));
            g.drawCenteredString(font,v<0?"—":v+"%",x+15,38,v>=80?MINT:GOLD);
        }
        for(var kind:OmegaModule.Kind.values()){
            int i=kind.ordinal(),x=169+i*22,v=mods.length==7?mods[i]:0;
            ItemStack unit=icon("module_"+kind.moduleId());
            g.renderItem(unit,x,52);
            g.drawCenteredString(font,Math.abs(v)+"/"+kind.maxStackSize(),x+8,71,v==kind.maxStackSize()?MINT:GOLD);
            bind(x,50,21,32,unit.getHoverName().getString()+(v<0?" · "+ui("off"):""),()->{
                String path="module_"+kind.moduleId();
                for(var n:CodexEntry.ALL)if(n.id().equals(CodexIndex.node(path)))showEntry(n,path);
            });
            if(v<0)g.fill(x,68,x+16,70,0xffff6555);
        }
        if(signal<2)return;
        int parallel=live.contains("parallel")?live.getInt("parallel"):-1;
        int seconds=live.getInt("streak")/20;
        if(parallel<0){textBlock(g,ui("unknown"),169,89,149,4,MUTED);return;}
        label(g,ui("load")+"  "+parallel+" / 100    "+seconds+" / 30 s",169,86,151,WHITE);
        g.fill(169,97,317,100,0xff394042);g.fill(169,97,169+Math.min(148,seconds*148/30),100,MINT);
        int y=104;
        for(String k:List.of("stable","deck","aiming")){
            boolean ok=live.getBoolean(k);
            String msg=ui(switch(k){case "stable"->"stability";case "deck"->"platform";default->"sight";});
            label(g,(ok?"✓ ":"- ")+msg,169,y,149,ok?MINT:GOLD);y+=11;
        }
        if(signal>=4 && live.getBoolean("stable") && live.getBoolean("deck") && live.getBoolean("aiming")
              && charge.length==4 && mods.length==7 && Arrays.stream(charge).allMatch(v->v>=80)){
            for(var kind:OmegaModule.Kind.values())if(mods[kind.ordinal()]!=kind.maxStackSize())return;
            label(g,ui("readyToCross"),169,143,151,BLUE);
        }
    }
    private void textBlock(GuiGraphics g,String text,int x,int y,int width,int count,int color) {
        int topY=y;
        for(var row:lines(text,width)){
            if(count--<=0){if(mx>=x&&mx<=x+width&&my>=topY&&my<=y)tip=Component.literal(text);break;}
            g.drawString(font,row,x,y,color,false);y+=10;
        }
    }
    private String topic(int index,String part){
        return ui("tuner."+TOPICS[index]+"."+part);
    }

    private void selectTopic(int next){
        tutorial=next;
        example=0;
        showTip=false;
        selectStage(2);
    }

    private void selectDemo(int index){
        example=index;
        // Only synchronize recipes already available in this journal entry.
        if(!entry.view().equals("RECIPE")||!recipeStack.isEmpty())return;
        var scene=demos.get(index);
        String target=switch(entry.id()){
            case "ch2_ammo_craft" -> scene.middle();
            case "ch1_alloys_branch","ch3_tier_alloys","ch3_factories","ch3_storage" -> scene.right();
            case "ch5_horizon_anchor" -> scene.right();
            default -> null;
        };
        if(target!=null){
            int match=selected.indexOf(target);
            if(match>=0)variant=match;
        }
    }

    private void demo(GuiGraphics g){
        CodexDemo.draw(g,font,this::icon,demos.get(example),example,time,entry.id().equals("ch5_tactical_servo"));
        for(int i=0;i<demos.size();i++){
            int value=i,x=7+152*i/demos.size(),w=152*(i+1)/demos.size()-152*i/demos.size()-2;
            button(g,x,111,w,15,demos.get(i).text()[0],null,()->selectDemo(value));
            if(i==example)g.fill(x+2,124,x+w-2,126,MINT);
        }
    }

    private void diagram(GuiGraphics g){
        String topic=TOPICS[tutorial];
        diagrams.draw(g,topic,example,time);
        var choices=CodexPipeDiagram.options(topic);
        if(choices.isEmpty()){
            label(g,CodexPipeDiagram.text("keep"),9,114,146,MINT);
            return;
        }
        for(int i=0;i<choices.size();i++){
            int value=i,x=7+152*i/choices.size(),w=152*(i+1)/choices.size()-152*i/choices.size()-2;
            button(g,x,111,w,15,CodexPipeDiagram.text(choices.get(i)),null,()->example=value);
            if(i==example)g.fill(x+2,124,x+w-2,126,MINT);
        }
    }

    private void tunerGuide(GuiGraphics g){
        if(tutorial==CONTENTS){
            var tool=icon(TUNER);
            g.renderItem(tool,168,3);
            label(g,tool.getHoverName().getString(),188,8,132,MINT);
            for(int i=0;i<TOPICS.length;i++){
                int index=i;
                var title=topic(i,"title");
                button(g,169,21+i*15,151,14,title,null,()->selectTopic(index));
            }
            button(g,169,144,74,15,ui("tuner.recipe"),null,()->recipe(tool));
            button(g,245,144,75,15,ui("tuner.pipes"),null,()->{
                tutorial=PRODUCTS;
                if(selected.get(variant).equals(TUNER))variant=0;
            });
            return;
        }
        label(g,topic(tutorial,"title"),170,8,149,MINT);
        g.hLine(170,317,20,0xff444c4c);
        int y=26;
        for(String step:topic(tutorial,"steps").split("\n")){
            g.fill(170,y+3,173,y+6,BLUE);
            for(var line:lines(step,139)){
                g.drawString(font,line,177,y,WHITE,false);
                y+=10;
            }
            y+=3;
        }
        button(g,169,144,61,15,ui("tuner.index"),null,()->selectTopic(CONTENTS));
        pager(g,236,144,tutorial,TOPICS.length,this::selectTopic);
    }

    private int wire;
    private void wireless(GuiGraphics g){
        label(g,ui("device")+"  /  "+icon("wireless_linker").getHoverName().getString(),169,9,150,BLUE);
        diagrams.wireless(g,wire,time);
        textBlock(g,ui("wire"+wire),171,64,145,6,WHITE);
        pager(g,203,143,wire,6,i->wire=i);
        button(g,197,124,96,14,tr("gui.recipe"),null,()->recipe(icon("wireless_linker")));
    }
    private void product(GuiGraphics g,String path){
        ItemStack stack=icon(path);
        String name=stack.getHoverName().getString();
        label(g,name,170,8,150,MINT);
        if(mx>=166&&my<22)tip=stack.getHoverName();
        boolean module=path.startsWith("module_");
        boolean weapon=entry.chapter()==2&&!entry.id().equals("ch2_ammo_craft")&&!module;
        boolean showcase=weapon||entry.view().equals("GALLERY")||module;
        if(showcase){
            g.pose().pushPose();
            g.pose().translate(245,51,0);
            g.pose().mulPose(Axis.YP.rotationDegrees(rotation));
            g.pose().scale(3,3,1);g.renderItem(stack,-8,-8);g.pose().popPose();
            if(mx>=168&&my>=25&&my<79)tip=Component.literal(ui("rotateItem"));
            if(module){
                String key=path.substring(7),fit=entry.icon();
                for(var k:OmegaModule.Kind.values())if(k.moduleId().equals(key))fit="meka_omega_"+switch(k.slot()){
                    case LEGS->"leggings";case HEAD->"helmet";case FEET->"boots";default->"bodyarmor";};
                label(g,ui("fit")+" · "+icon(fit).getHoverName().getString(),170,79,148,BLUE);
                if(entry.id().equals("ch5_fold"))key(g,ui("foldAction"),binding("omega_fold"),95);
                else textBlock(g,I18n.get("description.mekanismarmory."+key),170,90,147,3,WHITE);
            }else if(weapon){
                if(path.equals("atomic_edge")){
                    key(g,ui("strike"),minecraft.options.keyAttack,83);
                    key(g,ui("verdict"),minecraft.options.keyUse,98);
                }else{
                    key(g,ui("shot"),minecraft.options.keyAttack,81);
                    if(!path.equals("meka_pistol"))key(g,ui("focus"),minecraft.options.keyUse,94);
                    else label(g,ui("auto"),170,94,140,BLUE);
                    key(g,ui("reload"),binding("gun_reload"),107);
                    List<String> ammo=switch(path){
                        case "meka_pistol" -> List.of("magazine_star","round_star_pulse");
                        case "meka_sniper" -> List.of("meka_sniper_magazine","round_starpiercer","round_nullpoint");
                        default -> List.of("magazine_normal","round_normal","round_armor_piercing","round_explosive");
                    };
                    for(int i=0;i<ammo.size();i++){
                        var round=icon(ammo.get(i));
                        int y=23+i*17;
                        g.renderItem(round,168,y);
                        bind(168,y,16,16,round.getHoverName().getString(),()->recipe(round));
                    }
                }
            }else if(entry.id().equals("ch6_outpost"))key(g,ui("recallAction"),binding("horizon_recall"),92);
            else textBlock(g,ui(entry.id().equals("ch6_signal")?"signal5":"rotateItem"),170,84,147,4,BLUE);
        }else drawRecipe(g,stack,25);
        pager(g,203,124,variant,selected.size(),i->{variant=i;page=0;rotation=0;});
        if(entry.id().equals(PIPES)){
            button(g,169,141,81,16,ui("tuner.open"),null,()->selectTopic(CONTENTS));
            button(g,252,141,68,16,tr("gui.recipe"),null,()->recipe(stack));
        }else if(entry.chapter()<6)button(g,189,141,110,16,tr("gui.recipe"),null,()->recipe(stack));
    }
    private net.minecraft.client.KeyMapping binding(String suffix){
        for(var k:minecraft.options.keyMappings)if(k.getName().equals("key.mekanismarmory."+suffix))return k;
        return minecraft.options.keyUse;
    }
    private void key(GuiGraphics g,String label,net.minecraft.client.KeyMapping key,int y){
        label(g,label,170,y,65,MUTED);label(g,key.getTranslatedKeyMessage().getString(),237,y,82,WHITE);
    }
    private void drawRecipe(GuiGraphics g,ItemStack stack,int y){
        var recipe=book.lookup(stack,minecraft.level);
        if(recipe==null){
            g.renderItem(stack,237,y+16);
            textBlock(g,ui("noRecipe"),176,y+48,140,3,MUTED);
            return;
        }
        label(g,recipe.method(),170,y,149,BLUE);
        for(int i=0;i<recipe.slots().size();i++){
            int x=182+i%3*18,sy=y+13+i/3*18;
            ItemStack[] options=recipe.slots().get(i);
            g.fill(x-1,sy-1,x+16,sy+16,0xff394043);
            if(options.length>0)slot(g,options[(int)(time/1250%options.length)],x,sy);
        }
        label(g,"→",248,y+35,15,MINT);slot(g,recipe.output(),276,y+31);
        textBlock(g,recipe.info(),170,y+70,149,2,WHITE);
    }
    private void slot(GuiGraphics g,ItemStack stack,int x,int y){
        g.renderItem(stack,x,y);g.renderItemDecorations(font,stack,x,y);
        if(mx>=x&&mx<x+16&&my>=y&&my<y+16)tip=stack.getHoverName();
    }

    @Override public boolean mouseClicked(double x,double y,int button){
        if(closing!=0 || Util.getMillis()-started<LIFT_MS+WAKE_MS)return false;
        if(button==1){
            if(blueprint!=null && !inspecting && recipeStack.isEmpty() && blueprint.click((x-left)/scale,(y-top)/scale,1))return true;
            back();return true;
        }
        if(button!=0)return false;
        double a=(x-left)/scale,b=(y-top)/scale;
        touchX=(int)a;touchY=(int)b;pressed=Util.getMillis();rejected=false;
        CodexHands.tap(a,b);CodexPacket.send("click","");
        sound(1.6f);
        if(seeking&&search.mouseClicked(a,b,button))return true;
        for(var hit:hits)if(hit.contains(a,b)){hit.action.run();return true;}
        if(seeking)return true;
        if(entry==null)panning=clue<0&&prologue==0&&a>0&&a<W&&b>18&&b<146;
        else if(recipeStack.isEmpty()){
            if(blueprint!=null)return !inspecting&&blueprint.click(a,b,button);
            rotating=a>166&&a<324&&b>21&&b<80;
        }
        return true;
    }
    @Override public boolean mouseDragged(double x,double y,int button,double dx,double dy){
        if(button!=0)return false;
        if(panning){view.x[view.chapter]+=dx/scale;view.y[view.chapter]+=dy/scale;constrain();}
        else if(rotating)rotation+=dx/scale*2;
        else if(inspecting||blueprint==null||!recipeStack.isEmpty()||!blueprint.drag(dx/scale,dy/scale))return false;
        moving=true;
        touchX=(int)((x-left-3*dx)/scale);touchY=(int)((y-top-3*dy)/scale);
        return true;
    }
    @Override public boolean mouseReleased(double x,double y,int button){
        panning=rotating=moving=false;
        if(blueprint!=null)blueprint.release();
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double horizontal,double dy){
        if(closing!=0 || Util.getMillis()-started<LIFT_MS+WAKE_MS)return true;
        int dir=dy>0?1:-1;
        if(seeking)matchesPage=Mth.clamp(matchesPage-dir,0,Math.max(0,(results.size()-1)/5));
        else if(clue>=0){if(recipeStack.isEmpty())clue=Mth.clamp(clue-dir,0,lastClue());}
        else if(prologue>0)return true;
        else if(entry==null)zoom(dir);
        else if((x-left)/scale<164 && showingDemo && stage==2)selectDemo(Math.floorMod(example-dir,demos.size()));
        else if((x-left)/scale<164 && tutorial>=0 && stage==2 && !showTip && recipeStack.isEmpty()){
            int count=CodexPipeDiagram.options(TOPICS[tutorial]).size();
            if(count>1)example=Math.floorMod(example-dir,count);
        }
        else if((x-left)/scale<164)page=Mth.clamp(page-dir,0,Math.max(0,pages-1));
        else if(!recipeStack.isEmpty())return true;
        else if(tutorial!=PRODUCTS)selectTopic(Mth.clamp(tutorial-dir,CONTENTS,TOPICS.length-1));
        else if(blueprint!=null)return !inspecting&&blueprint.scroll((x-left)/scale,(y-top)/scale,dy);
        else if(entry.id().equals("ch3_wireless"))wire=Math.floorMod(wire-dir,6);
        else variant=Math.floorMod(variant-dir,selected.size());
        return true;
    }
    @Override public boolean charTyped(char ch,int modifiers){return seeking&&search.charTyped(ch,modifiers);}
    @Override public boolean keyPressed(int key,int scan,int modifiers){
        if(key==GLFW.GLFW_KEY_ESCAPE){back();return true;}
        if(seeking)return search.keyPressed(key,scan,modifiers);
        if(key==GLFW.GLFW_KEY_F && hasControlDown()){home(view.chapter);seeking=true;search.setFocused(true);filter();return true;}
        return super.keyPressed(key,scan,modifiers);
    }
}
