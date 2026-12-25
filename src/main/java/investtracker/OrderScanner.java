package investtracker;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.ContainerScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.chat.Component;

/** Main-thread reads only. Call from the Hypixel client tick. Never sends commands or clicks. */
final class OrderScanner {
    private OrderScanner(){}

    static String profile(Minecraft mc){
        var connection=mc.getConnection();
        if(connection==null || mc.player==null)return "";
        String found="";
        for(var entry:connection.getListedOnlinePlayers()){
            var name=entry.getTabListDisplayName();
            if(name==null)continue;
            String profile=OrderParser.profile(name.getString());
            if(profile.isEmpty())continue;
            if(!found.isEmpty()&&!found.equals(profile))return "";
            found=profile;
        }
        return found;
    }

    /** Include duplicate orders as separate slots. Missing rows never indicate cancellation. */
    static List<OrderParser.Event> scan(Minecraft mc){
        if(!(mc.gui.screen() instanceof ContainerScreen screen) || mc.player==null ||
                mc.player.containerMenu!=screen.getMenu())return List.of();
        var connection=mc.getConnection();
        if(connection==null)return List.of();
        String title=screen.getTitle().getString();
        if(!OrderParser.isOrders(title))return List.of();
        String player=connection.getLocalGameProfile().name();
        var chest=screen.getMenu().getContainer();
        List<OrderParser.Event> rows=new ArrayList<>();
        for(int i=0;i<chest.getContainerSize();i++){
            var stack=chest.getItem(i);
            if(stack.isEmpty())continue;
            var lore=stack.get(DataComponents.LORE);
            if(lore==null || lore.lines().isEmpty())continue;
            var event=OrderParser.row(title,stack.getHoverName().getString(),
                    lore.lines().stream().map(Component::getString).toList(),i,player);
            if(event!=null)rows.add(event);
        }
        return List.copyOf(rows);
    }
}
