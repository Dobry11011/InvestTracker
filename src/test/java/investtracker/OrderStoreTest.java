package investtracker;

import java.nio.file.*;
import java.util.*;
import com.google.gson.JsonParser;
import investtracker.OrderStore.Row;

public final class OrderStoreTest {
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("InvestTracker заказы #1 + ");
        try{exercise(dir);}
        finally{
            try(var files=Files.walk(dir)){
                for(Path path:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);
            }
        }
        System.out.println("OrderStoreTest OK (profiles, transaction rollback, SQLite backups, CSV and JSON)");
    }
    private static void exercise(Path dir)throws Exception{
        Row buy=new Row("A","orders","coal",1,"{\"filled\":0}");
        Row part=new Row("A","orders","coal",2,"{\"filled\":5}");
        Row sell=new Row("A","orders","=1+3",3,"{\"name\":\"Уголь, \\\"цена\\\"\",\"amount\":-1,\"note\":\"  +1\"}");
        Row event=new Row("A","events","coal",4,"{\"event\":\"filled\"}");
        Row other=new Row("B","orders","coal",2,"{\"name\":\"Private B\"}");
        Path copy;
        try(OrderStore db=new OrderStore(dir)){
            assert db.latestBackup()==null;
            assert db.size()>0 && Files.isRegularFile(dir.resolve("investtracker.db"));
            db.put(buy);db.putAll(List.of(part,sell,event,other));
            assert db.count("A",null)==3 && db.count("A","orders")==2 && db.count("B","events")==0;
            assert db.list("A","orders").equals(List.of(sell,part));
            assert db.list("A",null,1).equals(List.of(event));
            assert db.list("B",null).equals(List.of(other));
            try{
                db.putAll(List.of(buy,new Row("A","orders","test",4,"invalid")));
                throw new AssertionError("Malformed JSON accepted");
            }catch(IllegalStateException expected){}
            assert db.list("A","orders").equals(List.of(sell,part));
            String csv=Files.readString(db.export("A","orders",2,true));
            assert csv.startsWith("\ufeffprofile,type,id,time,json") && csv.contains("Уголь, \"\"цена\"\"");
            assert csv.contains("\"'=1+3\"")&&csv.contains("\"'  +1\"")&&csv.contains(",-1,");
            assert !csv.contains("Private B")&&!csv.contains("event");
            var all=JsonParser.parseString(Files.readString(db.export("A",false))).getAsJsonArray();
            assert all.size()==3;
            var json=JsonParser.parseString(Files.readString(db.export("A",null,2,3,false))).getAsJsonArray();
            assert json.size()==1;
            assert json.get(0).getAsJsonObject().getAsJsonObject("data").get("filled").getAsInt()==5;
            copy=db.backup();
            assert db.latestBackup().equals(copy);
        }
        try(OrderStore db=new OrderStore(dir)){
            assert db.list("A",null).size()==3;
            db.delete("A","orders","coal");
            assert db.list("A","orders").equals(List.of(sell));
            db.clear("A","orders");
            assert db.list("A",null).equals(List.of(event));
            db.clear("A",null);
            assert db.list("A",null).isEmpty()&&db.list("B",null).equals(List.of(other));
            Path bad=dir.resolve("backups/bad.db");
            Files.writeString(bad,"not a database");
            try{db.restore(bad);throw new AssertionError("Bad backup accepted");}
            catch(IllegalStateException expected){}
            assert db.list("B",null).equals(List.of(other));
            db.restore(copy);
            assert db.list("A","orders").equals(List.of(sell,part));
            assert db.list("B",null).equals(List.of(other));
            db.restore(db.latestBackup());
            assert db.list("A",null).isEmpty(); // pre-restore safety copy
        }
    }
}
