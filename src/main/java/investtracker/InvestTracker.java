package investtracker;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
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
    private boolean wasConnected;
    private boolean lastAuction,lastAfk;

    @Override public void onInitializeClient() {
        icons=new ItemIcons(market);
        settings=new Settings(FabricLoader.getInstance().getConfigDir().resolve("investtracker.properties"));
        key=KeyMappingHelper.registerKeyMapping(new KeyMapping("key.investtracker.open",InputConstants.KEY_F8,
                KeyMapping.Category.register(id("market"))));
        ClientTickEvents.END_CLIENT_TICK.register(mc->{
            boolean connected=hypixel(mc);
            if(wasConnected && !connected && mc.getCurrentServer()==null && mc.player==null)session.reset();
            wasConnected=connected;
            while(key.consumeClick()){
                if(mc.gui.screen()==null && mc.player!=null)mc.gui.setScreen(new Panel(lastAuction));
            }
        });
        ClientReceiveMessageEvents.GAME.register((message,overlay)->{
            if(!overlay && hypixel(Minecraft.getInstance())){
                session.setBazaarTax(settings.tax(market.quad));
                session.accept(message.getString(),System.currentTimeMillis());
            }
        });
        ScreenEvents.AFTER_INIT.register((mc,screen,w,h)->{
            if(!(screen instanceof AbstractContainerScreen<?>))return;
            int kind=Hud.menu(screen.getTitle().getString());
            // Product submenus can be titled e.g. "Mining ➜ Coal" without "Bazaar".
            if(screen instanceof ContainerScreen || kind!=0)attachPanel(screen,kind);
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(mc->market.close());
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
            }else if(kind!=0 && settings.hud && hypixel(Minecraft.getInstance()))renderHud(g,kind);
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
        int h=w*Hud.HEIGHT/Hud.WIDTH;
        if(hud==null)hud=new Surface("hud",Hud.WIDTH,Hud.HEIGHT);
        long now=System.currentTimeMillis();
        if(lastMenu!=kind || now-hudTime>=500){
            boolean ah=kind==2;
            Hud.render(hud.canvas,icons::icon,session.snapshot(ah,now),ah,session.holdings(ah).size());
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
        Panel(boolean auction){
            super(Component.literal("InvestTracker"));
            ui=new Dashboard(settings,session,market,this::onClose);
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
            if(surface==null)surface=new Surface("panel",Dashboard.W,Dashboard.H);
            int width=g.guiWidth(),height=g.guiHeight();
            double scale=Math.min(width*.925/Dashboard.W,height*.91/Dashboard.H);
            w=(int)Math.round(scale*Dashboard.W);h=(int)Math.round(scale*Dashboard.H);
            left=(width-w)/2;top=(height-h)/2;
            long now=System.currentTimeMillis();
            if(dirty || now-lastDraw>=500 || (now-lastDraw>=65 && (x!=hoverX||y!=hoverY))){
                if(ui.tab==Dashboard.AFK)settings.afk.purse=wallet(Minecraft.getInstance());
                ui.render(surface.canvas,icons::icon,localX(x),localY(y),now);
                surface.upload();lastDraw=now;hoverX=x;hoverY=y;dirty=false;
            }
            surface.draw(g,left,top,w,h);
        }
        @Override public boolean mouseClicked(MouseButtonEvent e,boolean dbl){
            if(key.matchesMouse(e) && e.button()!=InputConstants.MOUSE_BUTTON_LEFT){onClose();return true;}
            if(e.button()!=InputConstants.MOUSE_BUTTON_LEFT)return false;
            if(!dirty)ui.click(localX(e.x()),localY(e.y()));
            setTextInput(ui.editing());
            dirty=true;return true;
        }
        @Override public boolean mouseDragged(MouseButtonEvent e,double dx,double dy){
            if(e.button()!=InputConstants.MOUSE_BUTTON_LEFT)return false;
            ui.afk.drag(localX(e.x()));dirty=true;return true;
        }
        @Override public boolean mouseReleased(MouseButtonEvent e){
            ui.afk.release();return true;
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
