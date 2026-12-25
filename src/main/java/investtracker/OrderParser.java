package investtracker;

import java.math.BigDecimal;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Read-only interpretation of server text. The caller supplies only system messages
 * from Hypixel or raw server lore from an open orders menu, never arbitrary chat.
 */
final class OrderParser {
    private OrderParser(){}

    enum Kind { SETUP, FILLED, CLAIM, CANCEL, FLIP, SNAPSHOT }

    // Missing counts and amounts are -1. A CLAIM's quantity is the increment, not
    // the order size. "approximate" never substitutes for a confirmed fill.
    record Event(Kind kind,boolean buy,String item,int quantity,int filled,int claimed,
                 double price,double coins,int slot,int claimable,int approximate){
        Event(Kind kind,boolean buy,String item,int quantity,int filled,int claimed,
              double price,double coins,int slot){
            this(kind,buy,item,quantity,filled,claimed,price,coins,slot,-1,-1);
        }
    }

    private static final Pattern COLORS=Pattern.compile("§.");
    private static final Pattern SPACES=Pattern.compile("[\\s\\p{Zs}]+");
    private static final String N="(?:[0-9]{1,3}(?:,[0-9]{3})++|[0-9]++)";
    private static final String DEC=N+"(?:\\.\\d++)?";
    private static final String MONEY="("+DEC+"[kKmMbB]?)";
    private static final String PRODUCT="("+N+") ?x (.{1,128}?)";
    private static final String SIDE="(Buy Order|Sell Offer)";
    private static final String COINS=MONEY+" coins?";
    private static final Pattern SETUP=Pattern.compile(SIDE+" Setup! "+PRODUCT+" for "+COINS+"[.!]");
    private static final Pattern FILLED=Pattern.compile("Your "+SIDE+" for "+PRODUCT+" was filled!");
    private static final Pattern BUY_CLAIM=Pattern.compile("Claimed "+PRODUCT+" worth "+COINS
            +" bought for "+MONEY+"(?: coins?)? each!");
    private static final Pattern SELL_CLAIM=Pattern.compile("Claimed "+COINS+" from selling "+PRODUCT
            +" at "+MONEY+"(?: coins?)? each!");
    private static final Pattern REFUND=Pattern.compile("Cancelled! Refunded "+COINS+" from cancelling Buy Order!",Pattern.CASE_INSENSITIVE);
    private static final Pattern RETURN=Pattern.compile("Cancelled! (?:Refunded|Returned) "+PRODUCT
            +" from cancelling Sell Offer!",Pattern.CASE_INSENSITIVE);
    private static final Pattern FLIP=Pattern.compile("Order Flipped! "+PRODUCT+" for [+-]?"+COINS
            +" of total expected (?:profit|loss)[.!]");
    private static final Pattern PROFILE=Pattern.compile("(?:You are playing on profile|Profile): "
            +"([a-zA-Z0-9_]{1,24}(?: [a-zA-Z0-9_]{1,24})?)"
            +"(?: \\(Co-op\\))?(?: [♲Ⓑ☀]+)?",Pattern.CASE_INSENSITIVE);

    private static final Pattern MENU=Pattern.compile("(?:Your Bazaar Orders|Co-op Bazaar Orders|Bazaar Orders|Manage Orders)"
            +"(?: \\(\\d+/\\d+\\))?",Pattern.CASE_INSENSITIVE);
    private static final Pattern NAME=Pattern.compile("(BUY|SELL) (.{1,128})");
    private static final Pattern AMOUNT=Pattern.compile("(Order|Offer) amount: ("+N+")x");
    private static final Pattern PRICE=Pattern.compile("Price per unit: ("+DEC+") coins?");
    private static final Pattern OWNER=Pattern.compile("By: (?:\\[[^]]{1,24}] )?([a-zA-Z0-9_]{1,16})");
    private static final Pattern PROGRESS=Pattern.compile("Filled: "+MONEY+"/"+MONEY+"(?: (?:\\("+DEC+"%\\)|100%!))?");
    private static final Pattern AVAILABLE=Pattern.compile("You have ("+N+") items? to claim!");
    private static final Pattern CLAIMED=Pattern.compile("Claimed: ("+N+")(?:x| items?)?");

    private static String clean(String s){
        if(s==null || s.length()>1024)return "";
        return SPACES.matcher(COLORS.matcher(s).replaceAll("")).replaceAll(" ").strip();
    }
    static String profile(String text){
        var m=PROFILE.matcher(clean(text));
        return m.matches()?m.group(1).toLowerCase(Locale.ROOT):"";
    }

    private static boolean shortAmount(String s){return Character.isLetter(s.charAt(s.length()-1));}
    private static BigDecimal decimal(String s){
        int exponent=switch(Character.toLowerCase(s.charAt(s.length()-1))){
            case 'k' -> 3;case 'm' -> 6;case 'b' -> 9;default -> 0;
        };
        return new BigDecimal((exponent>0?s.substring(0,s.length()-1):s).replace(",","")).scaleByPowerOfTen(exponent);
    }
    private static int count(String s){return decimal(s).intValueExact();}
    private static double coins(String s){
        double n=decimal(s).doubleValue();
        if(!(n>0 && n<1e15))throw new ArithmeticException("invalid coins");
        return n;
    }
    private static double price(String s){
        if(shortAmount(s))return -1;
        long ticks=decimal(s).movePointRight(1).longValueExact();
        if(ticks<=0||ticks>10_000_000_000L)throw new ArithmeticException("invalid price");
        return ticks/10d;
    }
    private static double setupPrice(String s,int quantity){
        if(shortAmount(s))return -1;
        long ticks=decimal(s).movePointRight(1).longValueExact();
        if(ticks%quantity!=0)return -1;
        return price(BigDecimal.valueOf(ticks/quantity,1).toPlainString());
    }

    static Event message(String text){
        String line=clean(text);
        if(!line.startsWith("[Bazaar] "))return null;
        String s=line.substring(9);
        try{
            var m=SETUP.matcher(s);
            if(m.matches()){
                int qty=count(m.group(2));
                if(qty<=0)return null;
                return new Event(Kind.SETUP,m.group(1).equals("Buy Order"),m.group(3),qty,0,0,
                        setupPrice(m.group(4),qty),coins(m.group(4)),-1);
            }
            m=FILLED.matcher(s);
            if(m.matches()){
                int qty=count(m.group(2));
                return qty>0?new Event(Kind.FILLED,m.group(1).equals("Buy Order"),m.group(3),qty,qty,-1,-1,-1,-1):null;
            }
            m=BUY_CLAIM.matcher(s);
            boolean buy=m.matches();
            if(!buy){m=SELL_CLAIM.matcher(s);if(!m.matches())m=null;}
            if(m!=null){
                int qty=count(m.group(buy?1:2));
                if(qty<=0)return null;
                return new Event(Kind.CLAIM,buy,m.group(buy?2:3),qty,-1,-1,price(m.group(4)),coins(m.group(buy?3:1)),-1);
            }
            m=REFUND.matcher(s);
            if(m.matches()&&!shortAmount(m.group(1)))return new Event(Kind.CANCEL,true,"",-1,-1,-1,-1,coins(m.group(1)),-1);
            m=RETURN.matcher(s);
            if(m.matches()){
                int qty=count(m.group(1));
                return qty>0?new Event(Kind.CANCEL,false,m.group(2),qty,-1,-1,-1,-1,-1):null;
            }
            m=FLIP.matcher(s);
            if(m.matches()){
                int qty=count(m.group(1));
                // The amount in this message is estimated profit, not coins received.
                return qty>0?new Event(Kind.FLIP,true,m.group(2),qty,qty,-1,-1,-1,-1):null;
            }
        }catch(ArithmeticException | NumberFormatException malformed){return null;}
        return null;
    }

    static boolean isOrders(String title){return MENU.matcher(clean(title)).matches();}

    static Event row(String title,String label,List<String> lore,int slot,String player){
        if(!isOrders(title)||slot<0||slot>=54||lore==null||lore.size()>128)return null;
        var name=NAME.matcher(clean(label));
        if(!name.matches())return null;
        boolean buy=name.group(1).equals("BUY");
        String item=name.group(2);
        boolean owner=false,progress=false,complete=false;
        int qty=-1,filled=-1,approx=-1,total=-1,available=-1,claimed=-1;
        double unit=-1;
        try{
            for(String raw:lore){
                if(raw==null||raw.length()>1024)return null;
                String line=clean(raw);
                if(line.startsWith("By:")){
                    var m=OWNER.matcher(line);
                    if(owner||!m.matches()||!m.group(1).equalsIgnoreCase(player))return null;
                    owner=true;
                }else if(line.startsWith("Order amount:")||line.startsWith("Offer amount:")){
                    var m=AMOUNT.matcher(line);
                    if(qty!=-1||!m.matches()||buy!=m.group(1).equals("Order"))return null;
                    qty=count(m.group(2));
                }else if(line.startsWith("Price per unit:")){
                    var m=PRICE.matcher(line);
                    if(unit!=-1||!m.matches())return null;
                    unit=price(m.group(1));
                }else if(line.startsWith("Filled:")){
                    var m=PROGRESS.matcher(line);
                    if(progress||!m.matches())return null;
                    progress=true;
                    if(shortAmount(m.group(1)))approx=count(m.group(1));
                    else filled=count(m.group(1));
                    if(!shortAmount(m.group(2)))total=count(m.group(2));
                    complete=line.endsWith("100%!");
                }else if(line.startsWith("Claimed:")){
                    var m=CLAIMED.matcher(line);
                    if(m.matches())claimed=count(m.group(1));
                }else if(buy){
                    var m=AVAILABLE.matcher(line);
                    if(m.matches())available=count(m.group(1));
                }
            }
        }catch(ArithmeticException | NumberFormatException malformed){return null;}
        if(!owner&&!clean(title).toLowerCase(Locale.ROOT).startsWith("your bazaar orders"))return null;
        if(qty<=0 || unit<=0 || total!=-1 && total!=qty || filled>qty || available>qty || claimed>qty)return null;
        if(complete){
            if(filled>=0 && filled!=qty)return null;
            filled=qty;approx=-1;
        }
        if(!progress && available<0 && claimed<0)filled=0;
        if(filled>=0){
            if(available>filled||claimed>filled)return null;
            if(available>=0){
                if(claimed>=0 && claimed!=filled-available)return null;
                claimed=filled-available;
            }
        }else if(available>=0 && claimed>=0){
            if(claimed>qty-available)return null;
            filled=available+claimed;
        }
        return new Event(Kind.SNAPSHOT,buy,item,qty,filled,claimed,unit,-1,slot,available,approx);
    }
}
