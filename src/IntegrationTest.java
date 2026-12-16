import java.nio.file.*;
import java.util.*;
import java.util.function.BooleanSupplier;
import com.rabbitmq.client.*;
public class IntegrationTest {
 static final String RUN="it-"+UUID.randomUUID().toString().substring(0,8);
 static final Path DIR=Path.of("logs",RUN).toAbsolutePath();
 static final List<Process> workers=new ArrayList<>();
 static final List<String> results=new ArrayList<>();
 static Process start(String role,boolean shared)throws Exception{
  String cp=Path.of("build").toAbsolutePath()+";"+Path.of("lib").toAbsolutePath()+"/*";
  var p=new ProcessBuilder(Path.of(System.getProperty("java.home"),"bin","java.exe").toString(),"--enable-native-access=ALL-UNNAMED","-Dlab.prefix="+RUN+".","-Dlab.data="+DIR,"-cp",cp,"App",role,shared?"shared":"normal").redirectErrorStream(true).redirectOutput(DIR.resolve(role+(shared?"-shared":"")+"-"+System.nanoTime()+".log").toFile()).start();workers.add(p);return p;
 }
 static void waitFor(BooleanSupplier test,String message)throws Exception{
  long until=System.currentTimeMillis()+15000;while(System.currentTimeMillis()<until){if(test.getAsBoolean()){results.add("PASS "+message);System.out.println("PASS "+message);return;}Thread.sleep(100);}throw new AssertionError(message);
 }
 static long count(String role,boolean shared){try(var c=App.db(role,shared)){return ((Number)App.rows(c,"SELECT COUNT(*) AS n FROM events").get(0).get("n")).longValue();}catch(Exception e){return -1;}}
 static long consumers(Channel ch,String role,boolean shared){try{return ch.queueDeclarePassive(App.queue(role,shared)).getConsumerCount();}catch(Exception e){throw new RuntimeException(e);}}
 static App.Event event(String id,String course){return new App.Event(RUN+id,"SVTEST",course,3);}
 public static void main(String[]args)throws Exception{
  Files.createDirectories(DIR);System.setProperty("lab.prefix",RUN+".");System.setProperty("lab.data",DIR.toString());
  try(var conn=App.connect();var ch=conn.createChannel()){
   try{
    for(String role:App.CORE)App.bind(ch,role,false);
    start("email",false);Process tuition=start("tuition",false);start("timetable",false);
    waitFor(()->App.CORE.stream().allMatch(r->consumers(ch,r,false)==1),"core consumers ready");
    var first=event("-first","JAVA");App.publish(first,false,false);
    waitFor(()->App.CORE.stream().allMatch(r->count(r,false)==1),"Q1 all three receive one event");
    tuition.destroy();tuition.waitFor();waitFor(()->consumers(ch,"tuition",false)==0,"tuition stopped");
    for(int i=0;i<5;i++)App.publish(event("-offline"+i,"OFF"+i),false,false);
    waitFor(()->{try{return ch.queueDeclarePassive(App.queue("tuition",false)).getMessageCount()==5;}catch(Exception e){throw new RuntimeException(e);}},"Q3 five messages retained while tuition offline");
    tuition=start("tuition",false);waitFor(()->count("tuition",false)==6,"Q3 tuition catches up all five");
    App.bind(ch,"stats",false);start("stats",false);waitFor(()->consumers(ch,"stats",false)==1,"stats subscriber ready");
    App.publish(event("-stats","STATS"),false,false);waitFor(()->count("stats",false)==1,"Q4 new subscriber receives without publisher changes");
    waitFor(()->count("tuition",false)==7,"tuition up to date");
    tuition.destroy();tuition.waitFor();start("tuition",false);
    App.publish(first,false,true);
    waitFor(()->{try(var c=App.db("tuition",false)){return !App.rows(c,"SELECT * FROM audit WHERE status='DUPLICATE_SKIPPED'").isEmpty();}catch(Exception e){return false;}},"Q5 duplicate skipped after consumer restart");
    try(var c=App.db("tuition",false)){long sum=((Number)App.rows(c,"SELECT SUM(credits)*500000 AS total FROM registrations").get(0).get("total")).longValue();if(sum!=10500000)throw new AssertionError("Incorrect tuition "+sum);results.add("PASS Q5 total remains 10500000 VND");}
    App.bind(ch,"demo",true);for(String r:App.CORE)start(r,true);
    waitFor(()->consumers(ch,"demo",true)==3,"shared queue has three competing consumers");
    for(int i=0;i<9;i++)App.publish(event("-shared"+i,"SHARED"+i),true,false);
    waitFor(()->App.CORE.stream().mapToLong(r->count(r,true)).sum()==9,"Q2 shared queue distributes nine events, not 27 copies");
    for(String r:App.CORE)results.add("Shared queue "+r+": "+count(r,true)+" events");
    Files.write(DIR.resolve("RESULTS.txt"),results);System.out.println("EVIDENCE "+DIR);
   }finally{
    for(Process p:workers){p.destroy();p.waitFor();}
    for(String r:List.of("email","tuition","timetable","stats")){try(var cleanup=conn.createChannel()){cleanup.queueDelete(App.queue(r,false));}catch(Exception ignored){}}
    try(var cleanup=conn.createChannel()){cleanup.queueDelete(App.queue("demo",true));}catch(Exception ignored){}
    try(var cleanup=conn.createChannel()){cleanup.exchangeDelete(App.EX);cleanup.exchangeDelete(App.SHARED);}
   }
  }
 }
}


