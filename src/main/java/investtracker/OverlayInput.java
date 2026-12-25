package investtracker;

import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

import java.util.HashSet;
import java.util.Set;
import java.util.function.Supplier;

/** A true return value lets Fabric dispatch the event to the underlying container. */
final class OverlayInput {
    private final Supplier<GuiEventListener> panel;
    // Capture the matching release even if a press dismisses the overlay.
    private final Set<Integer> keys=new HashSet<>(), buttons=new HashSet<>();

    OverlayInput(Supplier<GuiEventListener> panel){this.panel=panel;}

    void bind(Screen parent,KeyMapping key,Runnable open){
        ScreenKeyboardEvents.allowKeyPress(parent).register((s,e)->press(e,key.matches(e),open));
        ScreenKeyboardEvents.allowKeyRelease(parent).register((s,e)->releaseKey(e));
        ScreenKeyboardEvents.allowCharType(parent).register((s,e)->character(e));
        ScreenMouseEvents.allowMouseClick(parent).register((s,e)->click(e,key.matchesMouse(e),open));
        ScreenMouseEvents.allowMouseRelease(parent).register((s,e)->releaseMouse(e));
        ScreenMouseEvents.allowMouseDrag(parent).register((s,e,dx,dy)->drag(e,dx,dy));
        ScreenMouseEvents.allowMouseScroll(parent).register((s,x,y,dx,dy)->scroll(x,y,dx,dy));
    }

    boolean press(KeyEvent e,boolean toggle,Runnable open){
        var view=panel.get();
        if(view==null && !toggle)return !keys.contains(e.key());
        if(!keys.add(e.key()) && (toggle || e.isEscape()))return false;
        if(view==null)open.run();
        else view.keyPressed(e);
        return false;
    }

    boolean releaseKey(KeyEvent e){return !keys.remove(e.key()) && panel.get()==null;}

    boolean character(CharacterEvent e){
        var view=panel.get();
        if(view==null)return keys.isEmpty();
        view.charTyped(e);
        return false;
    }

    boolean click(MouseButtonEvent e,boolean toggle,Runnable open){
        var view=panel.get();
        if(view==null && !toggle)return true;
        buttons.add(e.button());
        if(view==null)open.run();
        else view.mouseClicked(e,false);
        return false;
    }

    boolean releaseMouse(MouseButtonEvent e){
        var view=panel.get();
        if(view!=null)view.mouseReleased(e);
        return !buttons.remove(e.button()) && view==null;
    }

    boolean drag(MouseButtonEvent e,double dx,double dy){
        var view=panel.get();
        if(view==null)return !buttons.contains(e.button());
        view.mouseDragged(e,dx,dy);
        return false;
    }

    boolean scroll(double x,double y,double dx,double dy){
        var view=panel.get();
        if(view==null)return true;
        view.mouseScrolled(x,y,dx,dy);
        return false;
    }

    void reset(){keys.clear();buttons.clear();}
}
