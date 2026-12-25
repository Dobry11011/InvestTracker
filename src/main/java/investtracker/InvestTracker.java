package investtracker;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.sounds.SoundEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.client.input.*;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.PlayerTeam;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteOrder;
import java.util.*;

public final class InvestTracker implements ClientModInitializer {
    private Settings settings;
    private final Session session=new Session();
    private final Market market=new Market();
    private ItemIcons icons;
    private KeyMapping key;
    private Panel overlay;
    private final OverlayInput overlayInput=new OverlayInput(()->overlay);
    private Surface hud;
    private long hudTime;
    private int lastMenu;
    private OrderTracker orders;
    private long pollAt,hudGeneration;
    private final WindowsAlerts windows=new WindowsAlerts();
    private Surface notices;
    private List<Alerts.Notice> shown=List.of();
    private boolean lastAuction,lastAfk;

    @Override public void onInitializeClient() {
        icons=new ItemIcons(market);
        settings=new Settings(FabricLoader.getInstance().getConfigDir().resolve("investtracker.properties"));
        orders=new OrderTracker(settings,session,market);
        orders.initialize(FabricLoader.getInstance().getConfigDir().resolve("investtracker"));
        orders.alerts.output=this::notifyPlayer;
        HudElementRegistry.addLast(id("alerts"),(g,dt)->{
            if(Minecraft.getInstance().gui.screen()==null)renderNotices(g,false);
        });
        key=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.investtracker.open",InputConstants.KEY_F8,
                KeyMapping.Category.register(id("market"))));
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            if(!hypixel(mc))orders.disconnect();
            else if(mc.player!=null){
                orders.connect(mc.player.getUUID().toString());
                long now=System.currentTimeMillis();
                if(now>=pollAt){
                    pollAt=now+500;
                    orders.detect(OrderScanner.profile(mc),false);
                    if(mc.gui.screen() instanceof ContainerScreen)orders.scan(OrderScanner.scan(mc),now);
                    if(orders.watching()){
                        market.tick(false,settings,now);
                        orders.monitor(now);
                    }
                }
            }
            while(key.consumeClick()){
                if(mc.gui.screen()==null && mc.player!=null)mc.gui.setScreen(new Panel(lastAuction));
            }
        });
        ClientReceiveMessageEvents.GAME.register((message,overlay)->{
            Minecraft mc=Minecraft.getInstance();
            if(!overlay && hypixel(mc)&&mc.player!=null){
                orders.connect(mc.player.getUUID().toString());
                long now=System.currentTimeMillis();
                String text=message.getString();
                orders.detect(OrderParser.profile(text),true);
                session.setBazaarTax(settings.tax(market.quad));
                orders.message(text,now);
                session.accept(text,now);
            }
        });
        ScreenEvents.AFTER_INIT.register((mc,screen,w,h)->{
            if(!(screen instanceof AbstractContainerScreen<?>)){
                if(!(screen instanceof Panel))ScreenEvents.afterExtract(screen).register((s,g,x,y,dt)->renderNotices(g,false));
                return;
            }
            int kind=Hud.menu(screen.getTitle().getString());
            // Product submenus can be titled e.g. "Mining ➜ Coal" without "Bazaar".
            if(screen instanceof ContainerScreen || kind!=0)attachPanel(screen,kind);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc->{
            windows.close();market.close();orders.close();
        });
    }

    private void notifyPlayer(Alerts.Notice n){
        Minecraft mc=Minecraft.getInstance();
        var opt=orders.alerts.options;
        if(opt.sound.contains(n.kind)&&opt.volume>0)
            mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.EXPERIENCE_ORB_PICKUP,1f,opt.volume/100f));
        if(opt.windows==2||opt.windows==1&&mc.getWindow().isIconified())
            windows.show("InvestTracker • "+n.kind.title,n.text);
    }

    private void renderNotices(GuiGraphicsExtractor g,boolean avoidHud){
        var queue=orders.alerts.visible;
        var opt=orders.alerts.options;
        if(queue.isEmpty())return;
        long now=System.currentTimeMillis();
        queue.removeIf(n->now-n.time>=opt.seconds*1000L);
        if(!opt.enabled||opt.quiet)queue.clear();
        if(queue.isEmpty())return;
        var current=queue.stream().limit(Math.clamp(opt.count,1,3)).toList();
        if(!current.equals(shown)){
            if(notices==null)notices=new Surface("notifications",460,270);
            try(Paint p=new Paint(notices.canvas,icons::icon)){
                int y=0;
                for(var n:current){
                    p.box(0,y,460,82,13,0xee151720);
                    p.box(9,y+12,5,58,2,n.kind.color);
                    p.fit(n.kind.title,28,y+24,22,n.kind.color,415);
                    p.fit(n.text,28,y+55,19,Paint.FG,415);
                    y+=90;
                }
            }
            notices.upload();shown=current;
        }
        int w=Math.min(g.guiWidth()*27/100,460);
        if(avoidHud)w=Math.min(w,(g.guiWidth()-176)/2-16);
        if(w<60)return;
        g.nextStratum();
        notices.draw(g,opt.left||avoidHud?7:g.guiWidth()-w-7,7,w,w*270/460);
    }

    // Replacing the screen would remove its container. Draw a modal layer after
    // the container (including its tooltips), and leave it open on the server.
    private void attachPanel(Screen parent,int kind){
        overlayInput.bind(parent,key,()->overlay=new Panel(kind==2));
        ScreenEvents.afterTick(parent).register(screen->{if(overlay!=null)overlay.tick();});
        ScreenEvents.afterExtract(parent).register((screen,g,x,y,dt)->{
            if(overlay!=null){
                g.nextStratum();
                g.fill(0,0,g.guiWidth(),g.guiHeight(),0xad000000);
                overlay.extractRenderState(g,x,y,dt);
            }else if(hypixel(Minecraft.getInstance())){
                if(kind!=0&&settings.hud)renderHud(g,kind);
                renderNotices(g,kind!=0&&settings.hud);
            }
        });
        ScreenEvents.remove(parent).register(screen->{
            if(overlay!=null)overlay.onClose();
            overlayInput.reset();
        });
    }

    private static Identifier id(String path){return Identifier.fromNamespaceAndPath("investtracker",path);}
    private static boolean hypixel(Minecraft mc){
        var server=mc.getCurrentServer();
        if(server==null)return false;
        String host=server.ip.toLowerCase(Locale.ROOT).split(":",2)[0].replaceFirst("[.]$","");
        return host.equals("hypixel.net")||host.endsWith(".hypixel.net");
    }

    private static long wallet(Minecraft mc){
        if(mc.level==null || !hypixel(mc))return -1;
        var board=mc.level.getScoreboard();
        var sidebar=board.getDisplayObjective(DisplaySlot.SIDEBAR);
        if(sidebar==null)return -1;
        for(var row:board.listPlayerScores(sidebar)){
            if(row.isHidden())continue;
            var line=PlayerTeam.formatNameForTeam(board.getPlayersTeam(row.owner()),row.ownerName());
            long amount=AfkBook.parsePurse(line.getString());
            if(amount>=0)return amount;
        }
        return -1;
    }

    private void renderHud(GuiGraphicsExtractor g,int kind){
        int gap=Math.max(3,g.guiWidth()/72);
        int available=(g.guiWidth()-176)/2-2*gap;
        int w=Math.min(available,Math.min((int)(g.guiWidth()*.24*settings.hudScale/100),g.guiHeight()*9/10));
        if(w<56)return; // don't cover container slots at high GUI scale
        boolean ah=kind==2;
        int height=Hud.height(ah),h=w*height/Hud.WIDTH;
        if(hud==null||hud.canvas.getHeight()!=height){
            if(hud!=null)hud.release();
            hud=new Surface("hud",Hud.WIDTH,height);
            lastMenu=0;
        }
        long now=System.currentTimeMillis();
        if(lastMenu!=kind || now-hudTime>=500 || hudGeneration!=orders.generation()){
            hudGeneration=orders.generation();
            Hud.render(hud.canvas,icons::icon,session.snapshot(ah,now),ah,session.holdings(ah).size(),orders,14+7*settings.level);
            hud.upload();hudTime=now;lastMenu=kind;
        }
        hud.draw(g,g.guiWidth()-gap-w,gap,w,h);
    }

    private static final class Surface {
        final Identifier id;
        final BufferedImage canvas;
        final DynamicTexture texture;
        final int[] abgr;
        Surface(String name,int w,int h){
            id=id(name);
            canvas=new BufferedImage(w,h,BufferedImage.TYPE_INT_ARGB);
            abgr=new int[w*h];
            texture=new DynamicTexture("InvestTracker "+name,w,h,true);
            Minecraft.getInstance().getTextureManager().register(id,texture);
        }
        void upload(){
            int[] argb=((DataBufferInt)canvas.getRaster().getDataBuffer()).getData();
            for(int i=0;i<argb.length;i++){
                int c=argb[i];
                abgr[i]=(c&0xff00ff00)|((c>>16)&255)|((c&255)<<16);
            }
            var pixels=texture.getPixels();
            if(pixels==null)return;
            pixels.getPixelBytes().order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().put(abgr);
            texture.upload();
        }
        void draw(GuiGraphicsExtractor g,int x,int y,int w,int h){
            g.blit(id,x,y,x+w,y+h,0f,1f,0f,1f);
        }
        void release(){Minecraft.getInstance().getTextureManager().release(id);}
    }

    private final class Panel extends Screen {
        final Dashboard ui;
        Surface surface;
        int left,top,w,h,hoverX,hoverY;
        long lastDraw;
        boolean dirty=true,textInput;
        long generation=orders.generation();
        Panel(boolean auction){
            super(Component.literal("InvestTracker"));
            ui=new Dashboard(settings,session,market,this::onClose,orders);
            ui.switchMarket(auction);
            if(!auction && lastAfk)ui.go(Dashboard.AFK);
        }
        @Override public void onClose(){
            if(this==overlay){
                overlay=null;
                removed();
            }else super.onClose();
        }
        @Override public boolean isPauseScreen(){return false;}
        // SDL in 26.3 sends CharacterEvents only while a text field owns input.
        private void setTextInput(boolean active){
            if(textInput==active)return;
            textInput=active;
            minecraft.onTextInputFocusChange(this,active);
        }
        @Override public void tick(){market.tick(ui.auction,settings,System.currentTimeMillis());}
        int localX(double x){return (int)((x-left)*Dashboard.W/Math.max(w,1));}
        int localY(double y){return (int)((y-top)*Dashboard.H/Math.max(h,1));}

        @Override public void extractRenderState(GuiGraphicsExtractor g,int x,int y,float dt){
            if(generation!=orders.generation()){
                generation=orders.generation();
                boolean data=ui.tab==Dashboard.DATA;
                String notice=data?ui.notice:"";
                ui.go(data?Dashboard.DATA:1);ui.notice=notice;
                dirty=true;setTextInput(false);
            }
            if(surface==null)surface=new Surface("panel",Dashboard.W,Dashboard.H);
            int width=g.guiWidth(),height=g.guiHeight();
            double scale=Math.min(width*.925/Dashboard.W,height*.91/Dashboard.H);
            w=(int)Math.round(scale*Dashboard.W);h=(int)Math.round(scale*Dashboard.H);
            left=(width-w)/2;top=(height-h)/2;
            long now=System.currentTimeMillis();
            if(dirty || now-lastDraw>=500 || (now-lastDraw>=65 && (x!=hoverX||y!=hoverY))){
                if(ui.tab==Dashboard.AFK||ui.tab==Dashboard.ORDERS||ui.tab==Dashboard.ANALYTICS)
                    settings.afk.purse=wallet(Minecraft.getInstance());
                ui.render(surface.canvas,icons::icon,localX(x),localY(y),now);
                surface.upload();lastDraw=now;hoverX=x;hoverY=y;dirty=false;
            }
            surface.draw(g,left,top,w,h);
        }
        @Override public boolean mouseClicked(MouseButtonEvent e,boolean dbl){
            if(key.matchesMouse(e) && e.button()!=InputConstants.MOUSE_BUTTON_LEFT){onClose();return true;}
            if(e.button()!=InputConstants.MOUSE_BUTTON_LEFT)return false;
            if(!dirty&&generation==orders.generation())ui.click(localX(e.x()),localY(e.y()));
            setTextInput(ui.editing());
            dirty=true;return true;
        }
        @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy){
            if(e.button()!=InputConstants.MOUSE_BUTTON_LEFT)return false;
            ui.afk.drag(localX(e.x()));ui.alertPanel.drag(localX(e.x()));dirty=true;return true;
        }
        @Override public boolean mouseReleased(MouseButtonEvent e){
            ui.afk.release();ui.alertPanel.release();return true;
        }
        @Override public boolean mouseScrolled(double x,double y,double dx,double dy){
            if(dy!=0){ui.scroll(dy>0?-1:1);dirty=true;}
            return true;
        }
        @Override public boolean keyPressed(KeyEvent event){
            dirty=true;
            if(event.key()==InputConstants.KEY_ESCAPE){ui.escape();setTextInput(ui.editing());return true;}
            if(key.matches(event) && (!ui.editing() ||
                    event.key()>=InputConstants.KEY_F1 && event.key()<=InputConstants.KEY_F12)){
                onClose();return true;
            }
            if(ui.editing()){
                if(event.key()==InputConstants.KEY_BACKSPACE)ui.backspace();
                if(event.key()==InputConstants.KEY_RETURN||event.key()==InputConstants.KEY_NUMPADENTER)ui.confirm();
                setTextInput(ui.editing());
                return true;
            }
            return this==overlay || super.keyPressed(event);
        }
        @Override public boolean charTyped(CharacterEvent event){
            if(!ui.editing())return false;
            if(event.isAllowedChatCharacter())ui.type(event.codepointAsString());
            dirty=true;return true;
        }
        @Override public void removed(){
            setTextInput(false);
            lastAuction=ui.auction;
            if(!ui.auction)lastAfk=ui.tab==Dashboard.AFK;
            if(surface!=null){surface.release();surface=null;}
            super.removed();
        }
    }
}
