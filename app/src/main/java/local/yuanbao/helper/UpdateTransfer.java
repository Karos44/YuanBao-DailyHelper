package local.yuanbao.helper;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** One writer. Parallel readers offer a bounded sample, then only the winner continues. */
final class UpdateTransfer {
    static final int SAMPLE=384*1024;
    static final long LOW_RATE=256*1024;
    java.util.function.Consumer<String> trace=message->{};
    static final class Route {
        final String name,url;
        Route(String name,String url){this.name=name;this.url=url;}
    }
    interface Progress { void show(String detail,long bytes,long speed); }
    final long size;
    final String hash;
    final Progress observer;
    final int probeMs,stallMs,slowMs;
    volatile boolean cancelled;

    UpdateTransfer(long size,String hash,Progress observer){
        this(size,hash,observer,5000,8000,6000);
    }
    UpdateTransfer(long size,String hash,Progress observer,int probeMs,int stallMs,int slowMs){
        this.size=size;this.hash=hash;this.observer=observer;
        this.probeMs=probeMs;this.stallMs=stallMs;this.slowMs=slowMs;
    }
    static long now(){return System.nanoTime()/1000000;}
    static String seconds(long ms){return Math.max(0,(ms+999)/1000)+" 秒";}
    private boolean committed;
    synchronized void cancel(){
        if(!committed)cancelled=true;
    }
    void check()throws IOException{if(cancelled)throw new InterruptedIOException("已取消下载");}

    // A blocked DNS lookup or read cannot hold the UI countdown or write to disk.
    final class Reader implements Runnable {
        final Route route;
        final long offset;
        final BlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(64);
        volatile boolean stopped,ended,fullResponse;
        final long started=now();
        final CountDownLatch selected=new CountDownLatch(1);
        volatile long received,firstByte,sampledAt;
        volatile String error;
        volatile HttpURLConnection connection;
        final Thread thread;
        Reader(Route route,long offset){
            this.route=route;this.offset=offset;
            thread=new Thread(this,"update-"+route.name);
            thread.setDaemon(true);
            thread.start();
        }
        void close(){
            stopped=true;thread.interrupt();
            HttpURLConnection c=connection;
            if(c!=null && !ended)new Thread(c::disconnect,"update-close").start();
        }
        public void run(){
            try{
                HttpURLConnection c=(HttpURLConnection)new URL(route.url).openConnection();
                connection=c;
                if(stopped)return;
                c.setConnectTimeout(stallMs);
                c.setReadTimeout(stallMs);
                c.setRequestProperty("Accept","application/octet-stream");
                c.setRequestProperty("Accept-Encoding","identity");
                c.setRequestProperty("User-Agent","YuanBao-DailyHelper");
                if(offset>0)c.setRequestProperty("Range","bytes="+offset+"-");
                int status=c.getResponseCode();
                if(status==206){
                    String range="bytes "+offset+"-"+(size-1)+"/"+size;
                    if(!range.equals(c.getHeaderField("Content-Range")))throw new IOException("续传范围不符");
                }else if(status!=200)throw new IOException("HTTP "+status);
                fullResponse=status==200;
                long start=status==206?offset:0;
                if(c.getContentLengthLong()>=0 && c.getContentLengthLong()!=size-start)
                    throw new IOException("文件大小不符");
                try(InputStream in=new BufferedInputStream(c.getInputStream(),16384)){
                    byte[] buf=new byte[16384];
                    while(!stopped && !cancelled){
                        int n=in.read(buf);
                        if(n<0)break;
                        if(n==0)continue;
                        if(start+received+n>size)throw new IOException("文件过大");
                        if(received==0)firstByte=now();
                        queue.put(Arrays.copyOf(buf,n));
                        received+=n;
                        if(sampledAt==0 && (received>=SAMPLE || queue.remainingCapacity()==0 || start+received==size)){
                            sampledAt=now();
                            selected.await();
                        }
                    }
                    if(start+received!=size)error="连接中断";
                }
            }catch(Exception e){
                error=e instanceof SocketTimeoutException?"连接超时":
                    e instanceof UnknownHostException?"域名解析失败":
                    e.getClass()==IOException.class?e.getMessage():"网络连接失败";
            }finally{
                ended=true;
                if(connection!=null)connection.disconnect();
            }
        }
    }

    static boolean valid(File file,long size,String sha)throws IOException{
        if(!file.isFile() || file.length()!=size)return false;
        try{
            MessageDigest md=MessageDigest.getInstance("SHA-256");
            try(InputStream in=new FileInputStream(file)){
                byte[] buf=new byte[32768];int n;
                while((n=in.read(buf))!=-1)md.update(buf,0,n);
            }
            StringBuilder hex=new StringBuilder();
            for(byte b:md.digest())hex.append(String.format(Locale.ROOT,"%02x",b&255));
            return hex.toString().equalsIgnoreCase(sha);
        }catch(java.security.NoSuchAlgorithmException e){throw new IOException(e);}
    }

    static boolean worthTesting(long remaining,long rate){
        return rate<LOW_RATE && remaining>Math.max(1,rate)*8;
    }
    static boolean worthSwitching(long remaining,long current,long alternative,long costBytes){
        if(alternative<=0 || alternative<current*1.5)return false;
        double stay=remaining/(double)Math.max(1,current);
        double change=costBytes/(double)alternative;
        return stay-change>=3 && change<=stay*.75;
    }

    // Exclude connection latency from sustained rate, while damping tiny bursts.
    long rate(Reader r,long time){
        if(r.error!=null)return -1;
        long bytes=r.received;
        if(bytes==0)return 0;
        long end=r.sampledAt==0?time:r.sampledAt;
        return bytes*1000/Math.max(250,end-r.firstByte);
    }
    void measure(List<Reader> readers,long offset,String label,long currentRate)throws Exception{
        long start=now(),deadline=start+probeMs;
        StringJoiner names=new StringJoiner("、");
        for(Reader r:readers)names.add(r.route.name);
        while(true){
            check();
            long t=now(),left=deadline-t;
            observer.show(label+names+"\n"+seconds(left)+"后比较速度",offset,currentRate);
            boolean done=true,strong=false;
            for(Reader r:readers){
                if(!r.ended && r.sampledAt==0)done=false;
                if(r.error==null && r.received>=SAMPLE)strong=true;
            }
            // Give delayed handshakes a chance even when the first reader filled its buffer.
            if(left<=0 || done || (strong && t-start>=2000))break;
            Thread.sleep(Math.min(100,left));
        }
        long time=now();
        Map<Reader,Long> scores=new HashMap<>();
        for(Reader r:readers){
            long speed=rate(r,time);
            scores.put(r,speed);
            trace.accept(r.route.name+" 首包 "+(r.firstByte==0?"未到":(r.firstByte-r.started)+"ms")+
                "，样本 "+r.received+" B，"+(speed<0?r.error:speed/1024+" KiB/s"));
        }
        readers.sort((a,b)->Long.compare(scores.get(b),scores.get(a)));
    }

    // The current connection keeps receiving into its queue. Never discard it just for being slow.
    Reader challenge(Reader current,List<Route> options,long offset,long rate)throws Exception{
        List<Reader> trials=new ArrayList<>();
        Reader keep=null;
        long before=current.received,start=now();
        try{
            for(Route route:options)trials.add(new Reader(route,offset));
            measure(trials,offset,current.route.name+" 持续低速，复测：",rate);
            long t=now(),remaining=size-offset;
            long buffered=current.received-before;
            long recovered=buffered*1000/Math.max(250,t-start);
            long baseline=Math.max(rate,recovered);
            long pending=Math.max(0,remaining-buffered);
            if(!worthTesting(pending,baseline))return null;
            double bestTime=Double.MAX_VALUE;
            for(Reader alt:trials){
                long speed=rate(alt,t);
                long cost=alt.fullResponse?size:remaining;
                if(alt.received<Math.min(32768,cost) || !worthSwitching(pending,baseline,speed,cost))continue;
                double eta=cost/(double)speed;
                if(eta<bestTime){bestTime=eta;keep=alt;}
            }
            return keep;
        }finally{
            for(Reader trial:trials)if(trial!=keep)trial.close();
        }
    }

    void run(File file,List<Route> routes)throws Exception{
        if(size<=0 || hash==null || !hash.matches("[a-fA-F0-9]{64}"))
            throw new IOException("发布页缺少文件大小或 SHA-256，请重新检查更新");
        if(routes.isEmpty())throw new IOException("没有可用线路");
        List<Reader> race=new ArrayList<>();
        File part=new File(file.getPath()+".part");
        try(RandomAccessFile out=new RandomAccessFile(part,"rw")){
            out.setLength(0);
            for(Route route:routes)race.add(new Reader(route,0));
            measure(race,0,"测速：",0);
            List<Route> options=new ArrayList<>();
            for(int i=1;i<race.size();i++){
                options.add(race.get(i).route);
                race.get(i).close();
            }
            Reader active=race.get(0);
            while(true){
                check();
                active.selected.countDown();
                trace.accept("使用 "+active.route.name+"，请求起点 "+active.offset+" B");
                String reason=transfer(active,out,options,active==race.get(0)?"":"切换至 ");
                if(reason==null){
                    observer.show("正在校验 SHA-256",size,0);
                    if(valid(part,size,hash)){
                        check();
                        break;
                    }
                    out.setLength(0);
                    reason="安装包校验失败";
                }
                String failure=active.route.name+"："+reason;
                trace.accept(failure+"，已写入 "+out.length()+" B");
                if(options.isEmpty())throw new IOException(failure);
                active.close();
                observer.show(failure+"，正在切换",out.length(),0);
                if(replacement!=null){
                    active=replacement;
                    options.remove(active.route);
                    replacement=null;
                }else{
                    active=new Reader(options.remove(0),out.length());
                }
                race.add(active);
            }
        }finally{
            for(Reader r:race)if(!r.stopped)r.close();
        }
        // Cancel and final rename must agree on a single result. Keep hashing outside this lock.
        synchronized(this){
            check();
            java.nio.file.Files.move(part.toPath(),file.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE,java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            committed=true;
        }
    }

    private Reader replacement;
    String transfer(Reader r,RandomAccessFile out,List<Route> options,String prefix)throws Exception{
        boolean more=!options.isEmpty();
        long nextTrial=0;
        long last=now(),tick=last,window=last,bytes=0,windowBytes=0,speed=0;
        long initialBytes=r.received;
        boolean first=true;
        while(true){
            check();
            long t=now(),remaining=stallMs-(t-last);
            String name=prefix+r.route.name;
            if(remaining<=0)return "等待超时";
            if(first || t-last>=1000){
                observer.show((first?"连接 ":"等待数据 ")+name+" · "+seconds(remaining)+(more?"后切换":"后超时"),out.length(),0);
            }
            byte[] data=r.queue.poll(150,TimeUnit.MILLISECONDS);
            if(data==null){
                if(r.ended && r.queue.isEmpty())return r.error==null?"下载不完整":r.error;
                continue;
            }
            if(first){
                // Some mirrors ignore Range and return a complete file. Never append that to a partial APK.
                if(r.offset>0 && r.fullResponse)out.setLength(0);
                out.seek(out.length());
                first=false;tick=window=now();prefix="";
            }
            out.write(data);
            // Buffered probe bytes do not represent the live post-selection transfer rate.
            if(out.length()-(r.fullResponse?0:r.offset)>initialBytes){
                bytes+=data.length;windowBytes+=data.length;
            }
            last=now();
            if(last-tick>=900){
                speed=bytes*1000/(last-tick);
                bytes=0;tick=last;
            }
            if(more && last-window>=slowMs){
                long avg=windowBytes*1000/(last-window);
                if(last>=nextTrial && worthTesting(size-out.length(),avg)){
                    trace.accept(r.route.name+" 窗口均速 "+avg/1024+" KiB/s，复测备用线路");
                    replacement=challenge(r,options,out.length(),avg);
                    if(replacement!=null)return "持续低速";
                    trace.accept("未发现明显更快的备用线路，保持 "+r.route.name);
                    nextTrial=now()+20000;
                    last=tick=now();bytes=0;
                }
                window=last;windowBytes=0;
            }
            observer.show(r.route.name,out.length(),speed);
            if(out.length()==size)return null;
        }
    }
}
