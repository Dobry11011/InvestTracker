package investtracker;

import java.util.*;
import java.io.*;
import java.nio.file.*;

final class Settings {
    private final Path path;
    final AfkBook afk;
    int quantity=1000, level=0, ahFee=3, hudScale=100, minRoi=0, maxRisk=100;
    long budget=10_000_000L;
    boolean hud=true;
    int derpy=0; // automatic, normal, x4
    final Set<String> favorites=new TreeSet<>();
    boolean ioError;

    Settings(Path path) {
        this.path=path;
        afk=new AfkBook(path==null?null:path.resolveSibling("investtracker-portfolios.json"));
        if(path==null || !Files.isRegularFile(path)) return;
        Properties p=new Properties();
        try (var r=Files.newBufferedReader(path)) {
            p.load(r);
            quantity=(int)read(p,"quantity",1000,1,71680);
            level=(int)read(p,"level",0,0,2);
            budget=read(p,"budget",10_000_000,1,15_000_000_000L);
            ahFee=(int)read(p,"ahFee",3,0,30);
            hudScale=(int)read(p,"hudScale",100,65,125);
            derpy=(int)read(p,"derpy",0,0,2);
            minRoi=(int)read(p,"minRoi",0,0,100);
            maxRisk=(int)read(p,"maxRisk",100,0,100);
            hud=Boolean.parseBoolean(p.getProperty("hud","true"));
            for(String k:p.stringPropertyNames())
                if(k.startsWith("star.")) favorites.add(k.substring(5));
        } catch(IOException | IllegalArgumentException e) { ioError=true; }
    }

    private static long read(Properties p,String name,long def,long min,long max) {
        try { return Math.clamp(Long.parseLong(p.getProperty(name)),min,max); }
        catch(NumberFormatException e){return def;}
    }

    double tax(boolean quad) {
        return (.0125-level*.00125)*((derpy==2 || (derpy==0 && quad))?4:1);
    }

    void save(){
        if(path==null)return;
        Properties p=new Properties();
        p.setProperty("quantity",""+quantity);
        p.setProperty("budget",""+budget);
        p.setProperty("level",""+level);
        p.setProperty("ahFee",""+ahFee);
        p.setProperty("derpy",""+derpy);
        p.setProperty("hud",""+hud);
        p.setProperty("hudScale",""+hudScale);
        p.setProperty("minRoi",""+minRoi);
        p.setProperty("maxRisk",""+maxRisk);
        for(String id:favorites)p.setProperty("star."+id,"1");
        try {
            Files.createDirectories(path.getParent());
            Path tmp=Files.createTempFile(path.getParent(),"investtracker",".tmp");
            try(var w=Files.newBufferedWriter(tmp)){p.store(w,"InvestTracker");}
            Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);
            ioError=false;
        } catch(IOException e){ioError=true;}
    }
}
