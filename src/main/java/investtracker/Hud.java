package investtracker;

import java.awt.image.BufferedImage;
import java.util.Locale;
import java.util.function.Function;
import static investtracker.Paint.*;

final class Hud {
    static final int WIDTH=400, HEIGHT=330;
    static int height(boolean ah){return ah?HEIGHT:424;}
    // Only English trade menus. Avoid interpreting generic Minecraft inventories as markets.
    static int menu(String title) {
        String s=title.replaceAll("§.","").strip().toLowerCase(Locale.ROOT);
        if(s.startsWith("bazaar") || OrderParser.isOrders(title)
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
        render(image,icons,s,ah,count,null,0);
    }
    static void render(BufferedImage image,Function<String,BufferedImage> icons,Session.Snapshot s,boolean ah,
                       int count,OrderTracker tracker,int maxSlots){
        try(Paint p=new Paint(image,icons)) {
            boolean orders=!ah && tracker!=null && image.getHeight()>=height(false);
            p.box(0,0,WIDTH,orders?height(false):HEIGHT,14,0xa4000000);
            p.logo(20,29,8);p.bold("InvestTracker",65,29,24,FG);p.end(ah?"AH":"BAZAAR",380,29,18,ACC);
            p.line(20,55,380,55,0x494952,1);
            String[] titles={"Сессия","Прибыль ≈","Монет/час","Открытые позиции"};
            String[] values={timer(s.seconds()),delta(s.profit()),s.seconds()<60?"—":money(s.profit()*3600/s.seconds()),""+count};
            for(int i=0;i<(orders?3:4);i++){
                p.text(titles[i],20,78+i*32,21,FG);
                p.end(values[i],380,78+i*32,21,i==1 || i==2?s.profit()<0?RED:GREEN:FG);
            }
            if(orders){orders(p,tracker,maxSlots,s);return;}
            p.line(20,198,380,198,0x494952,1);
            if(s.item().isEmpty()){
                p.bold("Ожидание сделки",20,237,21,ACC);
                p.text("Данные из сообщений игры",20,277,19,FG);
            }else lastTrade(p,s,222);
        }
    }

    private static void lastTrade(Paint p,Session.Snapshot s,int y){
        p.bold("Последняя операция",20,y,18,ACC);
        p.icon(s.item(),20,y+20,32);p.fit(s.item(),64,y+33,22,FG,310);
        p.fit(s.stage(),20,y+67,20,FG,185);p.end(number(s.done())+" / "+number(s.total()),380,y+67,20,FG);
        p.box(20,y+87,360,8,4,0x545360);
        if(s.total()>0)p.box(20,y+87,(int)(360d*s.done()/s.total()),8,4,ACC);
    }
    private static void orders(Paint p,OrderTracker tracker,int maxSlots,Session.Snapshot s){
        int slots=0,ready=0,outbid=0,unknown=0;
        OrderTracker.Order latest=null;
        for(var row:tracker.orders()){
            if("UNKNOWN".equals(row.state))unknown++;
            if(!row.active())continue;
            slots++;
            if("FILLED".equals(row.state))ready++;
            if(row.outbid && "ACTIVE".equals(row.state))outbid++;
            if(latest==null || row.updated>latest.updated)latest=row;
        }
        p.line(20,166,380,166,0x494952,1);
        p.text("Ордера",20,190,21,FG);
        p.end(unknown>0?slots+"  ·  сверить "+unknown:slots+" / "+maxSlots,380,190,21,unknown>0?AMBER:FG);
        p.text("Заполнены",20,222,21,FG);p.end(""+ready,380,222,21,GREEN);
        p.text("Перебиты",20,254,21,FG);p.end(""+outbid,380,254,21,outbid>0?RED:GRAY);
        p.line(20,278,380,278,0x494952,1);
        if(latest==null){
            if(unknown==0&&!s.item().isEmpty()){lastTrade(p,s,304);return;}
            p.bold(unknown>0?"Нужно проверить ордера":"Нет отслеживаемых ордеров",20,321,21,ACC);
            p.text("Открой Manage Orders для сверки",20,367,19,FG);
            return;
        }
        p.icon(OrderPanel.icon(latest),20,293,32);
        p.fit(latest.item,63,309,22,FG,317);
        p.text(latest.buy?"Закупка":"Продажа",20,346,20,FG);
        p.end(OrderPanel.amount(latest),380,346,21,FG);
        OrderPanel.progress(p,latest,20,367,360,12);
        p.fit(OrderPanel.observation(latest,System.currentTimeMillis()),20,401,16,GRAY,360);
    }
}
