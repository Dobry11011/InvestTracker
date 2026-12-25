package investtracker;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.input.*;

/** Exercise the input router with real 26.3 events without launching the client. */
public final class OverlayTest {
    private static final class View implements GuiEventListener {
        boolean open;
        int scroll,clicks;
        String name="";
        public void setFocused(boolean focus){}
        public boolean isFocused(){return open;}
        public boolean keyPressed(KeyEvent e){if(e.isEscape())open=false;return false;}
        public boolean charTyped(CharacterEvent e){
            if(e.isAllowedChatCharacter())name+=e.codepointAsString();
            return true;
        }
        public boolean mouseClicked(MouseButtonEvent e,boolean dbl){
            clicks++;
            if(e.button()==InputConstants.MOUSE_BUTTON_LEFT)open=false;
            return false;
        }
        public boolean mouseScrolled(double x,double y,double dx,double dy){scroll+=(int)dy;return true;}
    }

    public static void main(String[] args){
        var view=new View();
        var input=new OverlayInput(()->view.open?view:null);
        Runnable open=()->view.open=true;
        var f8=new KeyEvent(InputConstants.KEY_F8,0,0);
        var esc=new KeyEvent(InputConstants.KEY_ESCAPE,0,0);
        var left=new MouseButtonEvent(3,4,new MouseButtonInfo(InputConstants.MOUSE_BUTTON_LEFT,0));
        var right=new MouseButtonEvent(3,4,new MouseButtonInfo(InputConstants.MOUSE_BUTTON_RIGHT,0));
        assert input.press(f8,false,open) && input.click(left,false,open) && !view.open;
        assert !input.press(f8,true,open) && view.open;
        assert !input.press(f8,true,()->{throw new AssertionError("F8 repeat");});
        assert !input.releaseKey(f8);
        "Ночной".codePoints().forEach(cp->{assert !input.character(new CharacterEvent(cp));});
        assert view.name.equals("Ночной");
        assert !input.scroll(0,0,0,-1) && view.scroll==-1;
        assert !input.click(right,false,open) && !input.releaseMouse(right) && view.open;
        assert !input.click(left,false,open) && !view.open && view.clicks==2;
        assert !input.drag(left,1,1) && !input.releaseMouse(left);
        assert input.click(left,false,open) && input.releaseMouse(left);
        assert !input.click(right,true,open) && view.open && !input.releaseMouse(right);
        assert !input.press(esc,false,open) && !view.open;
        assert !input.press(esc,false,open) && !input.releaseKey(esc);
        assert input.press(esc,false,open) && input.releaseKey(esc);
        System.out.println("OverlayTest OK (key repeats, mouse capture, Cyrillic input)");
    }
}
