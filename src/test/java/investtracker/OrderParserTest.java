package investtracker;

import java.util.List;
import static investtracker.OrderParser.*;
import static investtracker.OrderParser.Kind.*;

public final class OrderParserTest {
    public static void main(String[] args){
        var buy=message("§6[Bazaar] §aBuy Order Setup! §e2,000x Enchanted Iron Ingot for 12,400 coins.");
        assert buy.kind()==SETUP && buy.buy() && buy.quantity()==2000 && buy.coins()==12400 && buy.price()==6.2;
        var sell=message("[Bazaar] Sell Offer Setup! 447,199x Spider Essence for 486,999,711 coins.");
        assert !sell.buy() && sell.price()==1089;
        assert message("[Bazaar] Buy Order Setup! 3x Iron for 100 coins.").price()==-1;
        assert message("[Bazaar] Buy Order Setup! 1x Coal for 5k coins.").price()==-1;
        var filled=message("[Bazaar] Your Sell Offer for 2,000x Enchanted Iron Ingot was filled!");
        assert filled.kind()==FILLED && !filled.buy() && filled.filled()==2000 && filled.claimed()==-1;
        var sold=message("[Bazaar] Claimed 19.75 coins from selling 2x Iron at 10 each!");
        assert sold.kind()==CLAIM && !sold.buy() && sold.price()==10 && sold.coins()==19.75;
        var claimed=message("[Bazaar] Claimed 24x Nessie Shard worth 4.8M coins bought for 202k each!");
        assert claimed.kind()==CLAIM && claimed.buy() && claimed.quantity()==24 && claimed.coins()==4800000 && claimed.price()==-1;
        var cancel=message("[Bazaar] Cancelled! Refunded 40 coins from cancelling Buy Order!");
        assert cancel.kind()==CANCEL && cancel.buy() && cancel.item().isEmpty();
        assert message("[Bazaar] Cancelled! Refunded 4k coins from cancelling Buy Order!")==null;
        assert message("[Bazaar] Cancelled! Returned 10x Coal from cancelling Sell Offer!").kind()==CANCEL;
        var flipped=message("[Bazaar] Order Flipped! 500x Coal for 200.1 coins of total expected profit.");
        assert flipped.kind()==FLIP && flipped.coins()<0 && flipped.price()<0;
        for(String bad:List.of("Player: [Bazaar] Your Buy Order for 1x Coal was filled!",
                "[Bazaar] Buy Order Setup! 1x Coal for 0 coins.",
                "[Bazaar] Buy Order Setup! 0x Coal for 10 coins.",
                "[Bazaar] Buy Order Setup! 1,01x Coal for 10 coins.",
                "[Bazaar] Buy Order Setup! 1x Coal for 999999999999999999999 coins.",
                "[Bazaar] Your Buy Order for 999999999999999999x Coal was filled!",
                "[Bazaar] Your Buy Order for 1x Coal was filled! extra","[Bazaar] Sold 20x Coal for 50 coins!"))
            assert message(bad)==null:bad;
        assert profile("§aProfile: §6Lime ♲").equals("lime");
        assert profile("You are playing on profile: Kiwi (Co-op)").equals("kiwi");
        assert profile("Player: Profile: Kiwi").isEmpty();
        assert profile("§aProfile: Mystery Fruit").equals("mystery fruit");
        assert !isOrders("Bazaar ➜ Coal") && !isOrders("Order options");
        assert isOrders("§8Co-op Bazaar Orders") && isOrders("Your Bazaar Orders (1/2)");
        var lines=List.of("Order amount: 1,500x","Price per unit: 5,200.1 coins",
                "§aFilled: §e37/1.5k (2.5%)","You have 20 items to claim!","By: [MVP+] Alex");
        var item=row("Co-op Bazaar Orders","§a§lBUY §eGold",lines,12,"Alex");
        assert item.kind()==SNAPSHOT && item.buy() && item.slot()==12 && item.quantity()==1500;
        assert item.price()==5200.1 && item.filled()==37 && item.claimed()==17 && item.claimable()==20;
        assert !item.equals(row("Co-op Bazaar Orders","BUY Gold",lines,13,"Alex"));
        assert row("Co-op Bazaar Orders","BUY Gold",lines,12,"Steve")==null;
        assert row("Your Bazaar Orders","SELL Gold",lines,12,"Alex")==null;
        assert row("Chest","BUY Gold",lines,12,"Alex")==null;
        assert row("Your Bazaar Orders","BUY Gold",List.of("Order amount: 15x","Price per unit: 10 coins",
                "Filled: 5/11 (45.5%)"),0,"Alex")==null;
        var offer=List.of("Offer amount: 1,899x","Price per unit: 10 coins");
        assert row("Your Bazaar Orders","SELL Iron",offer,10,"Alex").filled()==0;
        assert row("Co-op Bazaar Orders","SELL Iron",offer,10,"Alex")==null;
        assert row("Manage Orders","SELL Iron",offer,10,"Alex")==null;
        var partial=List.of(offer.get(0),offer.get(1),"Filled: 1.2k/1.9k (63%)");
        var uncertain=row("Your Bazaar Orders","SELL Iron",partial,10,"Alex");
        assert uncertain.filled()==-1 && uncertain.approximate()==1200;
        assert row("Your Bazaar Orders","SELL Iron",List.of(offer.get(0),offer.get(1),
                "Filled: 1.9k/1.9k 100%!"),10,"Alex").filled()==1899;
        assert row("Your Bazaar Orders","SELL Iron",List.of(offer.get(0),offer.get(1),
                "Filled: unknown"),10,"Alex")==null;
        System.out.println("OrderParserTest OK (chat, profiles, order lore, ambiguous counts, co-op ownership)");
    }
}
