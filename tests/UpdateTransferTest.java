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
            if(path.equals("/recovered") && range==null)pause(900);
            if(path.equals("/delayed-fast"))pause(1500);
            int off=0;
            if(range!=null && !path.equals("/restart")){
                off=Integer.parseInt(range.substring(6,range.length()-1));
                resumes.incrementAndGet();
                x.getResponseHeaders().set("Content-Range","bytes "+off+"-"+(apk.length-1)+"/"+apk.length);
            }else if(range!=null)restarts.incrementAndGet();
            x.sendResponseHeaders(off==0?200:206,apk.length-off);
            OutputStream out=x.getResponseBody();
            if(path.equals("/dip")){
                out.write(apk,0,160000);out.flush();
                for(int i=0;i<14;i++){pause(70);out.write(apk[160000+i]);out.flush();}
                out.write(apk,160014,apk.length-160014);
                return;
            }
            if(path.equals("/early")){
                out.write(apk,0,147456);out.flush();
                for(int pos=147456;pos<apk.length;pos+=16384){
                    pause(140);out.write(apk,pos,Math.min(16384,apk.length-pos));out.flush();
                }
                return;
            }
            if(path.equals("/slow") || path.equals("/cut")){
                out.write(apk,0,180224);out.flush();
                // Let the successful sample win before simulating a mid-download disconnect.
                if(path.equals("/cut"))pause(350);
                if(path.equals("/slow")){
                    for(int i=0;i<15;i++){pause(80);out.write(apk[180224+i]);out.flush();}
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
            ok(UpdateTransfer.worthTesting(11*1024*1024,200*1024));
            ok(!UpdateTransfer.worthTesting(300*1024,200*1024));
            ok(!UpdateTransfer.worthTesting(11*1024*1024,300*1024));
            ok(UpdateTransfer.worthSwitching(8*1024*1024,200*1024,2*1024*1024,8*1024*1024));
            ok(!UpdateTransfer.worthSwitching(8*1024*1024,200*1024,220*1024,8*1024*1024));
            ok(!UpdateTransfer.worthSwitching(1024*1024,100*1024,500*1024,11*1024*1024));
            ok(!UpdateTransfer.worthSwitching(2*1024,1024,4000,2*1024));
            List<String> trace=new ArrayList<>();
            UpdateTransfer delayed=new UpdateTransfer(apk.length,sha,(text,n,v)->events.add(text));
            delayed.trace=trace::add;
            delayed.run(file,Arrays.asList(route("/early"),route("/delayed-fast")));
            ok(trace.stream().anyMatch(s->s.startsWith("使用 /delayed-fast")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            events.clear();trace.clear();
            UpdateTransfer switcher=job(events);
            switcher.trace=trace::add;
            switcher.run(file,Arrays.asList(route("/slow"),route("/recovered")));
            ok(trace.stream().anyMatch(s->s.startsWith("使用 /recovered")));
            ok(trace.stream().anyMatch(s->s.contains("持续低速")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            events.clear();trace.clear();
            UpdateTransfer stay=job(events);
            stay.trace=trace::add;
            stay.run(file,Arrays.asList(route("/dip"),route("/bad")));
            ok(trace.stream().anyMatch(s->s.contains("保持 /dip")));
            ok(trace.stream().noneMatch(s->s.startsWith("使用 /bad")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            events.clear();trace.clear();
            job(events).run(file,Arrays.asList(route("/hang"),route("/ok")));
            ok(UpdateTransfer.valid(file,apk.length,sha));
            ok(events.stream().anyMatch(s->s.contains("/hang") && s.contains("/ok") && s.contains("秒")));
            ok(events.contains("/ok"));
            events.clear();
            job(events).run(file,Arrays.asList(route("/cut"),route("/lag")));
            ok(resumes.get()>1);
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
            // Cancel at verification: a previous good APK must not get replaced.
            File candidate=dir.resolve("candidate.apk").toFile();
            UpdateTransfer[] verifying=new UpdateTransfer[1];
            verifying[0]=new UpdateTransfer(apk.length,sha,(text,n,v)->{
                if(text.contains("SHA-256"))verifying[0].cancel();
            });
            try{verifying[0].run(candidate,Arrays.asList(route("/ok")));throw new AssertionError();}
            catch(InterruptedIOException e){ok(verifying[0].cancelled);}
            ok(!candidate.exists() && UpdateTransfer.valid(file,apk.length,sha));
            Files.deleteIfExists(dir.resolve("candidate.apk.part"));
            // A late tap cannot turn an already committed APK into a cancelled download.
            delayed.cancel();
            ok(!delayed.cancelled);
            System.out.println(count+" download checks passed");
        }finally{
            server.stop(0);workers.shutdownNow();
            Files.deleteIfExists(dir.resolve("test.apk.part"));Files.deleteIfExists(file.toPath());Files.delete(dir);
        }
    }
}

