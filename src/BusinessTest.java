import java.nio.file.*;
public class BusinessTest {
 static void check(boolean ok,String message){if(!ok)throw new AssertionError(message);System.out.println("PASS: "+message);}
 public static void main(String[] args)throws Exception{
  String name="test-"+java.util.UUID.randomUUID();
  Path file=Path.of("data/"+name+".db");
  try{
   var e=new App.Event("evt-1","SVTEST","JAVA",3);
   try(var c=App.db(name,false)){
    check(App.apply(c,"tuition",e).equals("PROCESSED"),"first event processed");
    check(App.apply(c,"tuition",e).equals("DUPLICATE_SKIPPED"),"duplicate skipped");
    check(((Number)App.rows(c,"SELECT SUM(credits)*500000 AS total FROM registrations").get(0).get("total")).longValue()==1500000,"tuition charged once");
    boolean rejected=false;try{App.apply(c,"tuition",new App.Event("evt-1","SVTEST","JAVA",4));}catch(IllegalArgumentException x){rejected=true;}
    check(rejected,"conflicting event ID rejected");
    check(App.rows(c,"SELECT * FROM events").size()==1,"conflict transaction rolled back");
   }
   try(var c=App.db(name,false)){
    check(App.apply(c,"tuition",e).equals("DUPLICATE_SKIPPED"),"deduplication survives restart");
    App.apply(c,"tuition",new App.Event("evt-2","SVTEST","SQL",2));
    check(((Number)App.rows(c,"SELECT SUM(credits)*500000 AS total FROM registrations").get(0).get("total")).longValue()==2500000,"second course added correctly");
   }
   boolean invalid=false;try{App.parse("{\"event_id\":\"bad\",\"student_id\":\"SV1\",\"course_id\":\"JAVA\",\"credits\":0}");}catch(IllegalArgumentException x){invalid=true;}
   check(invalid,"invalid credits rejected");
   check(App.pricePerCredit()==500000,"default tuition price is configurable to 500000 VND");
   System.setProperty("lab.pricePerCredit","250000");
   check(App.pricePerCredit()==250000,"custom tuition price is applied");
   System.clearProperty("lab.pricePerCredit");
  }finally{Files.deleteIfExists(file);}
 }
}

