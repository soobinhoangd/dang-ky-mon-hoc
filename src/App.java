import com.rabbitmq.client.*;
import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.net.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.sql.*;
import java.util.*;
import java.util.concurrent.*;

public class App {
 static final Gson JSON=new Gson();
 static final String PREFIX=System.getProperty("lab.prefix", "");
 static final String EX=PREFIX+"course.registration", SHARED=PREFIX+"course.registration.shared";
 static final List<String> CORE=List.of("email","tuition","timetable");
 static long pricePerCredit(){
  String raw=System.getProperty("lab.pricePerCredit",System.getenv().getOrDefault("TUITION_PRICE_PER_CREDIT","500000"));
  try{long value=Long.parseLong(raw);if(value<1||value>1000000000L)throw new NumberFormatException();return value;}catch(NumberFormatException e){throw new IllegalArgumentException("Don gia phai tu 1 den 1.000.000.000 VND/tin chi");}
 }
 record Event(String event_id,String student_id,String course_id,int credits) {}
 static com.rabbitmq.client.Connection connect() throws Exception {
  ConnectionFactory f=new ConnectionFactory(); f.setHost("127.0.0.1"); f.setConnectionTimeout(5000); return f.newConnection();
 }
 static String queue(String role,boolean shared){return PREFIX+(shared?"course.demo.shared":"course."+role);}
 static void bind(Channel ch,String role,boolean shared)throws Exception{
  String ex=shared?SHARED:EX; ch.exchangeDeclare(ex,"fanout",true);
  ch.queueDeclare(queue(role,shared),true,false,false,null); ch.queueBind(queue(role,shared),ex,"");
 }
 static java.sql.Connection db(String role,boolean shared)throws Exception {
  java.sql.Connection c=DriverManager.getConnection("jdbc:sqlite:"+System.getProperty("lab.data","data")+"/"+(shared?"shared-":"")+role+".db");
  try(Statement s=c.createStatement()){
   s.execute("PRAGMA busy_timeout=5000");
   s.execute("CREATE TABLE IF NOT EXISTS events(event_id TEXT PRIMARY KEY,student_id TEXT,course_id TEXT,credits INTEGER,payload TEXT)");
   s.execute("CREATE TABLE IF NOT EXISTS registrations(student_id TEXT,course_id TEXT,credits INTEGER,PRIMARY KEY(student_id,course_id))");
   s.execute("CREATE TABLE IF NOT EXISTS audit(id INTEGER PRIMARY KEY AUTOINCREMENT,event_id TEXT,status TEXT,created TEXT DEFAULT CURRENT_TIMESTAMP)");
  } return c;
 }
 static Event parse(String body){
  Event e=JSON.fromJson(body,Event.class);
  if(e==null||e.event_id()==null||!e.event_id().matches("[A-Za-z0-9_-]{1,80}")||e.student_id()==null||!e.student_id().matches("[A-Za-z0-9_-]{1,30}")||e.course_id()==null||!e.course_id().matches("[A-Za-z0-9_-]{1,30}")||e.credits()<1||e.credits()>10) throw new IllegalArgumentException("Ma chi gom chu, so, _ hoac -; tin chi tu 1 den 10");
  return e;
 }
 static synchronized String apply(java.sql.Connection c,String role,Event e)throws Exception{
  c.setAutoCommit(false);
  try{
   boolean duplicate;
   try(PreparedStatement p=c.prepareStatement("SELECT payload FROM events WHERE event_id=?")){
    p.setString(1,e.event_id()); try(ResultSet r=p.executeQuery()){
     duplicate=r.next(); if(duplicate&&!r.getString(1).equals(JSON.toJson(e)))throw new IllegalArgumentException("event_id da ton tai voi noi dung khac");
    }
   }
   if(!duplicate){
    try(PreparedStatement p=c.prepareStatement("INSERT INTO events VALUES(?,?,?,?,?)")){
     p.setString(1,e.event_id());p.setString(2,e.student_id());p.setString(3,e.course_id());p.setInt(4,e.credits());p.setString(5,JSON.toJson(e));p.executeUpdate();
    }
    try(PreparedStatement p=c.prepareStatement("INSERT OR IGNORE INTO registrations VALUES(?,?,?)")){
     p.setString(1,e.student_id());p.setString(2,e.course_id());p.setInt(3,e.credits());p.executeUpdate();
    }
   }
   String status=duplicate?"DUPLICATE_SKIPPED":"PROCESSED";
   try(PreparedStatement p=c.prepareStatement("INSERT INTO audit(event_id,status) VALUES(?,?)")){p.setString(1,e.event_id());p.setString(2,status);p.executeUpdate();}
   c.commit();return status;
  }catch(Exception x){c.rollback();throw x;}finally{c.setAutoCommit(true);}
 }
 static void consume(String role,boolean shared)throws Exception{
  var conn=connect();var ch=conn.createChannel();bind(ch,role,shared);ch.basicQos(1);
  var database=db(role,shared);
  System.out.println("READY "+role+" queue="+queue(role,shared));
  ch.basicConsume(queue(role,shared),false,(tag,msg)->{
   try{
    Event e=parse(new String(msg.getBody(),StandardCharsets.UTF_8));String status=apply(database,role,e);
    System.out.println(role+" "+status+" "+JSON.toJson(e));
    if(status.equals("PROCESSED"))System.out.println(switch(role){
     case "email" -> "Da gui email cho SV "+e.student_id()+" (mo phong, khong gui email that)";
     case "tuition" -> "Hoc phi ("+pricePerCredit()+" VND/tin chi): "+JSON.toJson(rows(database,"SELECT student_id,SUM(credits)*"+pricePerCredit()+" AS total_vnd FROM registrations GROUP BY student_id"));
     case "stats" -> "Si so: "+JSON.toJson(rows(database,"SELECT course_id,COUNT(*) AS students FROM registrations GROUP BY course_id"));
     default -> "Thoi khoa bieu: "+JSON.toJson(rows(database,"SELECT * FROM registrations"));
    });
    ch.basicAck(msg.getEnvelope().getDeliveryTag(),false);
   }catch(IllegalArgumentException x){System.err.println("REJECT invalid: "+x.getMessage());ch.basicReject(msg.getEnvelope().getDeliveryTag(),false);}
   catch(Exception x){x.printStackTrace();ch.basicNack(msg.getEnvelope().getDeliveryTag(),false,true);Thread.yield();}
  },tag->{});
  new CountDownLatch(1).await();
 }
 static List<Map<String,Object>> rows(java.sql.Connection c,String sql)throws Exception{
  var result=new ArrayList<Map<String,Object>>();try(Statement s=c.createStatement();ResultSet r=s.executeQuery(sql)){
   while(r.next()){var row=new LinkedHashMap<String,Object>();for(int i=1;i<=r.getMetaData().getColumnCount();i++)row.put(r.getMetaData().getColumnLabel(i),r.getObject(i));result.add(row);}
  }return result;
 }
 static synchronized void publish(Event e,boolean shared,boolean replay)throws Exception{
  try(var database=db("publisher",false)){
   boolean exists=false;
   try(var p=database.prepareStatement("SELECT payload FROM events WHERE event_id=?")){p.setString(1,e.event_id());try(var r=p.executeQuery()){if(r.next()){exists=true;if(!r.getString(1).equals(JSON.toJson(e)))throw new IllegalArgumentException("Khong duoc thay noi dung event_id cu");}}}
   if(replay&&!exists)throw new IllegalArgumentException("Khong tim thay su kien cu");
   try(var conn=connect();var ch=conn.createChannel()){
    if(!shared)for(String role:CORE)bind(ch,role,false);else bind(ch,"demo",true);
    ch.confirmSelect();ch.basicPublish(shared?SHARED:EX,"",new AMQP.BasicProperties.Builder().contentType("application/json").deliveryMode(2).messageId(e.event_id()).build(),JSON.toJson(e).getBytes(StandardCharsets.UTF_8));ch.waitForConfirmsOrDie(5000);
   }
   if(!exists)apply(database,"publisher",e);
  }
 }
 static Map<String,Object> state()throws Exception{
  var out=new LinkedHashMap<String,Object>();
  for(String role:List.of("publisher","email","tuition","timetable","stats")){
   try(var c=db(role,false)){var item=new LinkedHashMap<String,Object>();item.put("events",rows(c,"SELECT * FROM events"));item.put("registrations",rows(c,"SELECT * FROM registrations"));item.put("audit",rows(c,"SELECT * FROM audit ORDER BY id DESC LIMIT 30"));
    item.put("totals",rows(c,"SELECT student_id,SUM(credits)*"+pricePerCredit()+" AS total_vnd FROM registrations GROUP BY student_id"));out.put(role,item);}
  }
  out.put("pricePerCredit",pricePerCredit());return out;
 }
 static void reply(HttpExchange x,int status,String type,String body)throws java.io.IOException{
  byte[] b=body.getBytes(StandardCharsets.UTF_8);x.getResponseHeaders().set("Content-Type",type+"; charset=utf-8");x.getResponseHeaders().set("Cache-Control","no-store");x.sendResponseHeaders(status,b.length);try(var o=x.getResponseBody()){o.write(b);}
 }
 static void web()throws Exception{
  try(var conn=connect();var ch=conn.createChannel()){for(String r:CORE)bind(ch,r,false);}catch(Exception e){System.err.println("RabbitMQ chua san sang. Web van mo; hay khoi dong broker truoc khi dang ky.");}
  var server=HttpServer.create(new InetSocketAddress("127.0.0.1",8080),0);
  server.createContext("/",x->{try{
   String path=x.getRequestURI().getPath();String method=x.getRequestMethod();
   if(path.equals("/")&&method.equals("GET"))reply(x,200,"text/html",Files.readString(Path.of("web/index.html")));
   else if(path.equals("/api/state")&&method.equals("GET"))reply(x,200,"application/json",JSON.toJson(state()));
   else if((path.equals("/api/register")||path.equals("/api/replay")||path.equals("/api/shared"))&&method.equals("POST")){
    byte[] body=x.getRequestBody().readNBytes(4097);if(body.length>4096)throw new IllegalArgumentException("Du lieu qua lon");
    Event e=parse(new String(body,StandardCharsets.UTF_8));publish(e,path.endsWith("shared"),path.endsWith("replay"));reply(x,200,"application/json",JSON.toJson(Map.of("published",e)));
   }else reply(x,404,"application/json","{\"error\":\"Not found\"}");
  }catch(IllegalArgumentException e){reply(x,400,"application/json",JSON.toJson(Map.of("error",e.getMessage())));}
   catch(Exception e){e.printStackTrace();reply(x,503,"application/json",JSON.toJson(Map.of("error","Khong xu ly duoc: "+e.getMessage())));}});
  server.setExecutor(Executors.newFixedThreadPool(8));server.start();System.out.println("WEB http://127.0.0.1:8080");
 }
 public static void main(String[] args)throws Exception{
  Files.createDirectories(Path.of("data"));String role=args.length==0?"web":args[0];boolean shared=args.length>1&&args[1].equals("shared");
  if(role.equals("web"))web();else if(List.of("email","tuition","timetable","stats").contains(role))consume(role,shared);else throw new IllegalArgumentException("Unknown role");
 }
}





