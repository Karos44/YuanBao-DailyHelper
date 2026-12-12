package local.yuanbao.helper;

import java.io.*;
import java.nio.file.*;
import java.util.Properties;
import local.yuanbao.helper.Updater.ReleaseInfo;

/** Only a matching, verified APK makes a sidecar eligible for installation. */
final class UpdateCache {
    private final File apk,record,pending;
    UpdateCache(File apk){
        this.apk=apk;
        record=new File(apk.getPath()+".meta");
        pending=new File(apk.getPath()+".next");
    }

    // Persist the candidate before download. Until the verified APK replaces the old one,
    // the previous record remains valid, including after a crash or cancellation.
    void prepare(ReleaseInfo info)throws IOException{
        Properties data=new Properties();
        data.setProperty("tag",info.tag);
        data.setProperty("notes",info.notes);
        data.setProperty("sha",info.sha);
        data.setProperty("size",Long.toString(info.size));
        try(FileOutputStream out=new FileOutputStream(pending)){
            data.store(out,null);
            out.getFD().sync();
        }
    }

    void promote()throws IOException{
        Files.move(pending.toPath(),record.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }

    private ReleaseInfo read(File f)throws IOException{
        if(!f.isFile())return null;
        Properties d=new Properties();
        try(FileInputStream in=new FileInputStream(f)){
            d.load(in);
            String tag=d.getProperty("tag",""),sha=d.getProperty("sha","");
            long bytes=Long.parseLong(d.getProperty("size","0"));
            if(bytes<=0 || tag.isEmpty() || !sha.matches("[a-fA-F0-9]{64}"))return null;
            return new ReleaseInfo(tag,d.getProperty("notes",""),Updater.RELEASES_PAGE,"",true,bytes,0,sha);
        }catch(IllegalArgumentException badMetadata){return null;}
    }

    ReleaseInfo restore(String installed)throws IOException{
        if(!apk.isFile()){
            record.delete();pending.delete();
            return null;
        }
        for(File f:new File[]{record,pending}){
            ReleaseInfo info=read(f);
            if(info==null || !UpdateTransfer.valid(apk,info.size,info.sha))continue;
            if(!Updater.isNewer(info.tag,installed)){clear();return null;}
            if(f==pending)promote();
            else pending.delete();
            return info;
        }
        // Keep a legacy APK without metadata until a Release digest can identify it.
        record.delete();pending.delete();
        return null;
    }

    static boolean newerAvailable(ReleaseInfo remote,ReleaseInfo local){
        return remote!=null && remote.hasUpdate && (local==null || Updater.isNewer(remote.tag,local.tag));
    }
    boolean matches(ReleaseInfo info)throws IOException{
        return info!=null && info.size>0 && UpdateTransfer.valid(apk,info.size,info.sha);
    }
    boolean clear(){
        record.delete();pending.delete();
        return !apk.exists() || apk.delete();
    }
}
