package local.yuanbao.helper;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;

/** One writer. Parallel readers offer a bounded sample, then only the winner continues. */
final class UpdateTransfer {
    static final int SAMPLE=128*1024;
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
        this(size,hash,observer,5000,8000,12000);
    }
    UpdateTransfer(long size,String hash,Progress observer,int probeMs,int stallMs,int slowMs){
        this.size=size;this.hash=hash;this.observer=observer;
        this.probeMs=probeMs;this.stallMs=stallMs;this.slowMs=slowMs;
    }
    static long now(){return System.nanoTime()/1000000;}
    static String seconds(long ms){return Math.max(0,(ms+999)/1000)+" 秒";}
    void cancel(){cancelled=true;}
    void check()throws IOException{if(cancelled)throw new InterruptedIOException("已取消下载");}

    // A blocked DNS lookup or read cannot hold the UI countdown or write to disk.
    final class Reader implements Runnable {
        final Route route;
        final long offset;
        final BlockingQueue<byte[]> queue=new ArrayBlockingQueue<>(64);
        volatile boolean stopped,ended,fullResponse;
        volatile long received;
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
                        queue.put(Arrays.copyOf(buf,n));
                        received+=n;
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

    void run(File file,List<Route> routes)throws Exception{
        if(size<=0 || hash==null || !hash.matches("[a-fA-F0-9]{64}"))
            throw new IOException("发布页缺少文件大小或 SHA-256，请重新检查更新");
        if(routes.isEmpty())throw new IOException("没有可用线路");
        List<Reader> race=new ArrayList<>();
        File part=new File(file.getPath()+".part");
        try(RandomAccessFile out=new RandomAccessFile(part,"rw")){
            out.setLength(0);
            StringJoiner names=new StringJoiner("、");
            for(Route route:routes){
                names.add(route.name);
                race.add(new Reader(route,0));
            }
            long deadline=now()+probeMs;
            while(true){
                check();
                boolean finished=true;
                for(Reader r:race)if(!r.ended && r.received<SAMPLE && r.queue.remainingCapacity()>0)finished=false;
                long left=deadline-now();
                observer.show("测速："+names+"\n"+seconds(left)+"后选用最快线路",0,0);
                if(left<=0 || finished || race.stream().anyMatch(r->r.received>=SAMPLE))break;
                Thread.sleep(100);
            }
            // Freeze measurements before sorting, while network readers are still active.
            Map<Reader,Long> sample=new HashMap<>();
            for(Reader r:race)sample.put(r,r.error==null?r.received:-1L);
            race.sort((a,b)->Long.compare(sample.get(b),sample.get(a)));
            for(int i=1;i<race.size();i++)race.get(i).close();
            String failure="";
            for(int i=0;i<race.size();i++){
                check();
                boolean more=i+1<race.size();
                Reader r=i==0?race.get(i):new Reader(race.get(i).route,out.length());
                try{
                    String reason=transfer(r,out,more,i==0?"":"切换至 ");
                    if(reason==null){
                        observer.show("正在校验 SHA-256",size,0);
                        if(valid(part,size,hash)){
                            check();
                            break;
                        }
                        out.setLength(0);
                        reason="安装包校验失败";
                    }
                    failure=r.route.name+"："+reason;
                    if(!more)throw new IOException(failure);
                    observer.show(failure+"，正在切换",out.length(),0);
                    Thread.sleep(500);
                }finally{r.close();}
            }
        }finally{
            for(Reader r:race)if(!r.stopped)r.close();
        }
        check();
        java.nio.file.Files.move(part.toPath(),file.toPath(),java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }

    String transfer(Reader r,RandomAccessFile out,boolean more,String prefix)throws Exception{
        long last=now(),tick=last,window=last,bytes=0,windowBytes=0,speed=0;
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
            bytes+=data.length;windowBytes+=data.length;
            last=now();
            if(last-tick>=900){
                speed=bytes*1000/(last-tick);
                bytes=0;tick=last;
            }
            if(more && last-window>=slowMs){
                if(windowBytes*1000/(last-window)<32*1024 && out.length()<size)return "持续低速";
                window=last;windowBytes=0;
            }
            observer.show(r.route.name,out.length(),speed);
            if(out.length()==size)return null;
        }
    }
}
