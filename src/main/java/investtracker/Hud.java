package investtracker;

import java.awt.image.BufferedImage;
import java.util.Locale;
import java.util.function.Function;
import static investtracker.Paint.*;

final class Hud {
    static final int WIDTH=400, HEIGHT=330;
    // Only English trade menus. Avoid interpreting generic Minecraft inventories as markets.
    static int menu(String title) {
        String s=title.replaceAll("§.","").strip().toLowerCase(Locale.ROOT);
        if(s.startsWith("bazaar") || s.contains("bazaar orders") || s.equals("manage orders")
            || s.startsWith("create buy order") || s.startsWith("create sell offer")
            || s.startsWith("buy instantly") || s.startsWith("sell instantly")
            || s.startsWith("buy order options") || s.startsWith("sell offer options")
            || s.startsWith("flip order"))return 1;
        if(s.startsWith("auction house") || s.startsWith("auctions browser") ||
            s.contains("auction view") || s.startsWith("manage auctions") ||
            s.startsWith("create auction") || s.startsWith("create bin auction") ||
            s.startsWith("your bids") || s.startsWith("auction browser") ||
            s.startsWith("auctions:") || s.startsWith("bin auction"))return 2;
        return 0;
    }
    static void render(BufferedImage image,Function<String,BufferedImage> icons,Session.Snapshot s,boolean ah,int count){
        try(Paint p=new Paint(image,icons)) {
            p.box(0,0,WIDTH,HEIGHT,14,0xa4000000);
            p.logo(20,29,8);p.bold("InvestTracker",65,29,24,FG);p.end(ah?"AH":"BAZAAR",380,29,18,ACC);
            p.line(20,55,380,55,0x494952,1);
            String[] titles={"Сессия","Прибыль ≈","Монет/час","Открытые позиции"};
            String[] values={timer(s.seconds()),delta(s.profit()),s.seconds()<60?"—":money(s.profit()*3600/s.seconds()),""+count};
            for(int i=0;i<4;i++){
                p.text(titles[i],20,78+i*32,21,FG);
                p.end(values[i],380,78+i*32,21,i==1 || i==2?s.profit()<0?RED:GREEN:FG);
            }
            p.line(20,198,380,198,0x494952,1);
            if(s.item().isEmpty()){
                p.bold("Ожидание сделки",20,237,21,ACC);
                p.text("Данные из сообщений игры",20,277,19,FG);
            }else{
                p.bold("Последняя операция",20,222,18,ACC);
                p.icon(s.item(),20,242,32);p.fit(s.item(),64,255,22,FG,310);
                p.text(s.stage(),20,289,20,FG);p.end(number(s.done())+" / "+number(s.total()),380,289,20,FG);
                p.box(20,309,360,8,4,0x545360);
                if(s.total()>0)p.box(20,309,(int)(360d*s.done()/s.total()),8,4,ACC);
            }
        }
    }
}
