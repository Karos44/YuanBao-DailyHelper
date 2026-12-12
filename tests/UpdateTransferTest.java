package local.yuanbao.helper;

import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

public class UpdateTransferTest {
    static int count;
    static void ok(boolean b){if(!b)throw new AssertionError("download check "+(count+1));count++;}
    static final byte[] apk=new byte[524288];
    static final AtomicInteger resumes=new AtomicInteger();
    static final AtomicInteger restarts=new AtomicInteger();
    static String base,sha;
    static void pause(long n){try{Thread.sleep(n);}catch(InterruptedException ignored){}}
    static void reply(HttpExchange x)throws IOException{
        String path=x.getRequestURI().getPath();
        try{
            if(path.equals("/hang"))pause(1600);
            if(path.equals("/lag") || path.equals("/restart"))pause(400);
            if(path.equals("/bad")){x.sendResponseHeaders(503,-1);return;}
            String range=x.getRequestHeaders().getFirst("Range");
            int off=0;
            if(range!=null && !path.equals("/restart")){
                off=Integer.parseInt(range.substring(6,range.length()-1));
                resumes.incrementAndGet();
                x.getResponseHeaders().set("Content-Range","bytes "+off+"-"+(apk.length-1)+"/"+apk.length);
            }else if(range!=null)restarts.incrementAndGet();
            x.sendResponseHeaders(off==0?200:206,apk.length-off);
            OutputStream out=x.getResponseBody();
            if(path.equals("/slow") || path.equals("/cut")){
                out.write(apk,0,180224);out.flush();
                // Let the successful sample win before simulating a mid-download disconnect.
                if(path.equals("/cut"))pause(350);
                if(path.equals("/slow")){
                    for(int i=0;i<15;i++){pause(80);out.write(1);out.flush();}
                }
                return;
            }
            if(path.equals("/corrupt"))out.write(new byte[apk.length]);
            else out.write(apk,off,apk.length-off);
        }finally{x.close();}
    }
    static UpdateTransfer.Route route(String p){return new UpdateTransfer.Route(p,base+p);}
    static UpdateTransfer job(List<String> events){
        return new UpdateTransfer(apk.length,sha,(text,n,v)->events.add(text),240,700,300);
    }
    public static void main(String[] args)throws Exception{
        new Random(77).nextBytes(apk);
        StringBuilder h=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(apk))h.append(String.format("%02x",b&255));
        sha=h.toString();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        base="http://127.0.0.1:"+server.getAddress().getPort();
        ExecutorService workers=Executors.newCachedThreadPool();
        server.setExecutor(workers);server.createContext("/",UpdateTransferTest::reply);server.start();
        Path dir=Files.createTempDirectory("yuanbao-update");
        File file=dir.resolve("test.apk").toFile();
        List<String> events=new ArrayList<>();
        try{
            job(events).run(file,Arrays.asList(route("/hang"),route("/ok")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            ok(events.stream().anyMatch(s->s.contains("/hang") && s.contains("/ok") && s.contains("秒")));
            ok(events.contains("/ok"));
            events.clear();
            job(events).run(file,Arrays.asList(route("/cut"),route("/lag")));
            ok(resumes.get()>0);
            ok(UpdateTransfer.valid(file,apk.length,sha));
            ok(events.stream().anyMatch(s->s.contains("切换")));
            events.clear();
            job(events).run(file,Arrays.asList(route("/slow"),route("/restart")));
            ok(restarts.get()>0);
            ok(events.stream().anyMatch(s->s.contains("持续低速")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            file.delete();
            try{job(events).run(file,Arrays.asList(route("/corrupt")));throw new AssertionError();}
            catch(IOException e){ok(e.getMessage().contains("校验失败"));}
            ok(!file.exists());
            events.clear();
            job(events).run(file,Arrays.asList(route("/hang"),route("/lag")));
            ok(events.stream().anyMatch(s->s.contains("超时")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            UpdateTransfer task=job(events);
            new Thread(()->{pause(100);task.cancel();}).start();
            try{task.run(file,Arrays.asList(route("/hang")));throw new AssertionError();}
            catch(InterruptedIOException e){ok(task.cancelled);}
            ok(UpdateTransfer.valid(file,apk.length,sha));
            System.out.println(count+" download checks passed");
        }finally{
            server.stop(0);workers.shutdownNow();
            Files.deleteIfExists(dir.resolve("test.apk.part"));Files.deleteIfExists(file.toPath());Files.delete(dir);
        }
    }
}

