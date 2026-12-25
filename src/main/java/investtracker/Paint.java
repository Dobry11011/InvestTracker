package investtracker;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;
import java.util.function.Function;

/** Pixel-independent UI. Coordinates are in the backing texture's design space. */
final class Paint implements AutoCloseable {
    static final int BG=0x101116, BLOCK=0x1a1c24, LINE=0x303342, FG=0xf4f5fa, GRAY=0xa8adc3,
            ACC=0xab96ff, TINT=0x36304e, GREEN=0x49d6a0, RED=0xff808a, AMBER=0xf5be62;
    static final String FACE=System.getProperty("os.name","").startsWith("Windows")?"Segoe UI":"Dialog";
    private final Graphics2D g;
    private final Function<String,BufferedImage> icons;
    private static final DecimalFormat PRICE;
    static {
        var sym=DecimalFormatSymbols.getInstance(Locale.ROOT);
        sym.setDecimalSeparator(','); sym.setGroupingSeparator(' ');
        PRICE=new DecimalFormat("#,##0.###",sym);
    }
    static String number(double x){return PRICE.format(x);}
    static String format(String fmt,Object... values){
        return String.format(Locale.ROOT,fmt,values).replace('.',',');
    }
    static String money(double x){
        double a=Math.abs(x);
        if(a>=1e9)return format("%.2fB",x/1e9);
        if(a>=1e6)return format("%.2fM",x/1e6);
        if(a>=10000)return format("%.1fK",x/1000);
        return number(Math.round(x*100)/100d);
    }
    static String delta(double n){return (n>0?"+":"")+money(n);}
    static String timer(long seconds){return String.format(Locale.ROOT,"%02d:%02d:%02d",seconds/3600,(seconds/60)%60,seconds%60);}
    static String duration(int min,int max){
        if(max<120)return min+"–"+max+" мин";
        if(max<1440)return format("%.1f–%.1f ч",min/60.,max/60.);
        return format("%.1f–%.1f д",min/1440.,max/1440.);
    }

    Paint(BufferedImage canvas,Function<String,BufferedImage> icons){
        this.icons=icons;
        g=canvas.createGraphics();
        g.setComposite(AlphaComposite.Clear);
        g.fillRect(0,0,canvas.getWidth(),canvas.getHeight());
        g.setComposite(AlphaComposite.SrcOver);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_FRACTIONALMETRICS,RenderingHints.VALUE_FRACTIONALMETRICS_ON);
    }
    @Override public void close(){g.dispose();}
    void box(int x,int y,int w,int h,int r,int c){
        g.setColor(new Color(c,(c>>>24)!=0));
        g.fillRoundRect(x,y,w,h,r*2,r*2);
    }
    void line(int x,int y,int x2,int y2,int c,int width) {
        g.setStroke(new BasicStroke(width,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.setColor(new Color(c));g.drawLine(x,y,x2,y2);
    }
    void dot(int x,int y,int r,int c){g.setColor(new Color(c));g.fillOval(x-r,y-r,r*2,r*2);}
    void outline(int x,int y,int w,int h,int r,int c) {
        g.setStroke(new BasicStroke(2)); g.setColor(new Color(c));
        g.drawRoundRect(x,y,w,h,r*2,r*2);
    }
    void text(String s,int x,int y,int size,int c){label(s,x,y,size,c,false,0,2000);}
    void bold(String s,int x,int y,int size,int c){label(s,x,y,size,c,true,0,2000);}
    void mid(String s,int x,int y,int size,int c){label(s,x,y,size,c,true,1,2000);}
    void end(String s,int x,int y,int size,int c){label(s,x,y,size,c,true,2,2000);}
    void fit(String s,int x,int y,int size,int c,int width){label(s,x,y,size,c,true,0,width);}
    void label(String s,int x,int y,int size,int c,boolean bold,int align,int max){
        g.setFont(new Font(FACE,bold?Font.BOLD:Font.PLAIN,size));
        g.setColor(new Color(c));
        FontMetrics fm=g.getFontMetrics();
        if(fm.stringWidth(s)>max){
            int cut=s.length();
            while(cut>0 && fm.stringWidth(s.substring(0,cut)+"…")>max)cut--;
            s=s.substring(0,cut)+"…";
        }
        g.drawString(s,x-(align*fm.stringWidth(s))/2,y+(fm.getAscent()-fm.getDescent())/2-1);
    }

    void logo(int x,int y,int unit){
        int r=unit;
        line(x,y+r,x+r,y,ACC,6);
        line(x+r,y,x+2*r,y+r,ACC,6);
        line(x+2*r,y+r,x+4*r,y-r,ACC,6);
        line(x+4*r,y-r,x+4*r,y,ACC,6);
        line(x+4*r,y-r,x+3*r,y-r,ACC,6);
    }
    void symbol(int k,int x,int y,int c){
        switch(k){
            case 0 -> {
                line(x-11,y,x,y-10,c,2);line(x,y-10,x+11,y,c,2);
                line(x-8,y,x-8,y+10,c,2);line(x+8,y,x+8,y+10,c,2);line(x-8,y+10,x+8,y+10,c,2);
            }
            case 1 -> {outline(x-10,y-10,16,16,8,c);line(x+4,y+4,x+11,y+11,c,3);}
            case 2 -> {for(int i=-1;i<=1;i++) {dot(x-9,y+i*7,2,c);line(x-3,y+i*7,x+10,y+i*7,c,2);}}
            case 3 -> {
                Path2D path=new Path2D.Double();
                for(int i=0;i<10;i++){
                    double a=Math.PI*i/5-Math.PI/2,d=(i%2==0)?12:6;
                    double px=x+Math.cos(a)*d,py=y+Math.sin(a)*d;
                    if(i==0)path.moveTo(px,py);else path.lineTo(px,py);
                }
                path.closePath();g.setColor(new Color(c));g.setStroke(new BasicStroke(2));g.draw(path);
            }
            case 4 -> {for(int i=0;i<3;i++)box(x-10+i*8,y+3-i*6,5,8+i*6,2,c);}
            case 5 -> {outline(x-10,y-10,20,20,10,c);line(x,y-6,x,y,c,2);line(x,y,x+5,y+3,c,2);}
            case 7 -> {
                g.setColor(new Color(c));g.setStroke(new BasicStroke(2.5f));
                Path2D moon=new Path2D.Double();
                moon.moveTo(x+2,y-12);moon.curveTo(x-17,y-13,x-15,y+14,x+2,y+11);
                moon.quadTo(x+10,y+10,x+12,y+2);moon.curveTo(x+2,y+6,x-4,y-5,x+2,y-12);
                g.draw(moon);
            }
            case 8,9 -> {
                g.setStroke(new BasicStroke(2));g.setColor(new Color(c));
                g.drawArc(x-7,y-7,14,14,0,k==8?180:360);
                for(int i=0;i<(k==8?5:8);i++){
                    double a=Math.PI*i/4;
                    int dx=(int)Math.round(10*Math.cos(a)),dy=-(int)Math.round(10*Math.sin(a));
                    line(x+dx,y+dy,x+dx*14/10,y+dy*14/10,c,2);
                }
                if(k==8){line(x-14,y+2,x+14,y+2,c,2);line(x-8,y+7,x+8,y+7,c,2);}
            }
            case 10 -> {
                line(x-8,y,x-3,y+5,c,3);line(x-3,y+5,x+8,y-6,c,3);
            }
            case 11 -> {
                g.setStroke(new BasicStroke(2));g.setColor(new Color(c));
                g.drawArc(x-9,y-9,18,18,40,285);
                line(x+7,y-6,x+7,y-12,c,2);line(x+7,y-6,x+1,y-6,c,2);
            }
            case 12 -> {
                line(x-9,y-7,x,y-11,c,2);line(x,y-11,x+9,y-7,c,2);
                g.setColor(new Color(c));g.setStroke(new BasicStroke(2));
                Path2D shield=new Path2D.Double();
                shield.moveTo(x-9,y-7);shield.quadTo(x-10,y+6,x,y+11);
                shield.quadTo(x+10,y+6,x+9,y-7);g.draw(shield);
            }
            case 13 -> {
                g.setStroke(new BasicStroke(2));g.setColor(new Color(c));
                g.drawArc(x-8,y-10,16,16,0,180);
                line(x-8,y-2,x-11,y+6,c,2);line(x+8,y-2,x+11,y+6,c,2);
                line(x-11,y+6,x+11,y+6,c,2);line(x-2,y+10,x+2,y+10,c,2);
            }
            case 14 -> {
                outline(x-9,y-10,18,21,3,c);
                for(int j=-1;j<=1;j++)line(x-4,y+j*5,x+4,y+j*5,c,2);
            }
            case 15 -> {
                line(x-10,y+7,x-3,y-1,c,2);line(x-3,y-1,x+2,y+3,c,2);
                line(x+2,y+3,x+11,y-8,c,2);line(x+11,y-8,x+5,y-8,c,2);line(x+11,y-8,x+11,y-2,c,2);
            }
            default -> {for(int i=0;i<3;i++){line(x-10,y-7+i*7,x+10,y-7+i*7,c,2);dot(x+(i==1?-4:4),y-7+i*7,3,c);}}
        }
    }
    void lock(int x,int y,boolean locked,int color){
        g.setColor(new Color(color));g.setStroke(new BasicStroke(2.4f));
        g.drawArc(x-(locked?6:0),y-12,12,14,0,180);
        outline(x-9,y-4,18,14,3,color);
        dot(x,y+3,2,color);
    }
    void dawn(int x,int y,int w,int h){
        Graphics2D sky=(Graphics2D)g.create(x,y,w,h);
        try{
            sky.setPaint(new GradientPaint(0,0,new Color(0x131733),w,0,new Color(0x75519c)));
            sky.fillRect(0,0,w,h);
            int sun=w-116;
            sky.setPaint(new RadialGradientPaint(sun,85,265,new float[]{0,.24f,1},
                new Color[]{new Color(0xffcb91),new Color(0xce87ac),new Color(0x00724f99,true)}));
            sky.fillRect(0,0,w,h);
            sky.setColor(new Color(0xffe5ac));sky.fillRect(sun-15,61,31,31);
            sky.setColor(new Color(0xdedffd));sky.fillRect(405,55,16,16);
            Random r=new Random(9);
            for(int i=0;i<54;i++)sky.fillRect(r.nextInt(w*2/3),r.nextInt(75),2,2);
            int layer=0;
            for(int c:new int[]{0x6b393363,0x97312855,0xcb15162d}){
                sky.setColor(new Color(c,true));
                for(int px=0;px<w;px+=10){
                    double wave=15*Math.cos(px*.017+layer)+9*Math.sin(px*.038+layer+1);
                    int top=(int)(76+layer*16+wave+r.nextDouble()*6)/4*4;
                    sky.fillRect(px,top,10,h);
                }
                layer++;
            }
            sky.setPaint(new GradientPaint(0,0,new Color(BG),0,70,new Color(BG,true)));
            sky.fillRect(0,0,w,70);
            sky.setPaint(new GradientPaint(0,88,new Color(BG,true),0,h,new Color(BG)));
            sky.fillRect(0,88,w,h);
        }finally{sky.dispose();}
    }
    void icon(String id,int x,int y,int size){
        BufferedImage item=icons==null?null:icons.apply(id);
        if(item!=null){g.drawImage(item,x,y,size,size,null);return;}
        // Stable, original pixel gem when no corresponding client sprite is available.
        Color base=Color.getHSBColor(Math.floorMod(id.hashCode(),360)/360f,.5f,.95f);
        int u=size/8;
        int[] palette={0,base.darker().darker().getRGB(),base.darker().getRGB(),base.getRGB(),base.brighter().getRGB(),0xeef3ff};
        String[] mask={"00111100","01344310","13455321","14333321","01233210","00122100","00011000"};
        for(int i=0;i<mask.length;i++)for(int j=0;j<8;j++){
            int v=mask[i].charAt(j)-'0';if(v>0)box(x+j*u,y+i*u,u,u,0,palette[v]);
        }
    }
}
