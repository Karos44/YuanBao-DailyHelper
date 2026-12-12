package local.yuanbao.helper;

import java.io.File;
import java.nio.file.*;
import java.security.MessageDigest;
import local.yuanbao.helper.Updater.ReleaseInfo;

public final class UpdateCacheTest {
    private static int checks;
    private static void ok(boolean value){
        if(!value)throw new AssertionError("cache check "+(checks+1));
        checks++;
    }
    private static ReleaseInfo release(String version,byte[] data)throws Exception{
        StringBuilder sha=new StringBuilder();
        for(byte b:MessageDigest.getInstance("SHA-256").digest(data))sha.append(String.format("%02x",b&255));
        return new ReleaseInfo(version,"说明\n测试","page","apk",true,data.length,1,sha.toString());
    }
    public static void main(String[] args)throws Exception{
        Path dir=Files.createTempDirectory("yuanbao-cache");
        File file=dir.resolve("update.apk").toFile();
        Path record=dir.resolve("update.apk.meta"),pending=dir.resolve("update.apk.next");
        byte[] a={1,2,3},b={4,5,6};
        ReleaseInfo old=release("v1.0.2",a),next=release("v1.0.3",b);
        String installed="1.0.1";
        UpdateCache cache=new UpdateCache(file);
        try{
            ok(cache.restore(installed)==null);
            Files.write(file.toPath(),a);
            ok(cache.restore(installed)==null && cache.matches(old));
            cache.prepare(old);cache.promote();
            ReleaseInfo local=new UpdateCache(file).restore(installed);
            ok(local.tag.equals(old.tag) && local.notes.equals(old.notes));
            ok(UpdateCache.newerAvailable(next,local));
            ok(!UpdateCache.newerAvailable(old,local));
            ok(!UpdateCache.newerAvailable(null,local));
            ok(!UpdateCache.newerAvailable(old,next));
            // A failed/cancelled download only staged metadata; the old APK remains usable.
            cache.prepare(next);
            ok(new UpdateCache(file).restore(installed).tag.equals(old.tag));
            ok(!Files.exists(pending) && cache.matches(old));
            // Process death between the verified APK rename and sidecar promotion.
            cache.prepare(next);
            Files.write(file.toPath(),b);
            ok(new UpdateCache(file).restore(installed).tag.equals(next.tag));
            ok(!Files.exists(pending) && Files.exists(record));
            ok(cache.restore("1.0.3")==null && !file.exists() && !Files.exists(record));
            cache.prepare(old);cache.promote();
            ok(cache.restore(installed)==null && !Files.exists(record));
            Files.write(file.toPath(),b);
            cache.prepare(old);cache.promote();
            ok(!cache.matches(old) && cache.restore(installed)==null);
            Files.write(record,new byte[]{1,2,3});
            ok(cache.restore(installed)==null);
            cache.prepare(next);cache.promote();
            cache.prepare(old);
            ok(cache.clear() && !file.exists() && !Files.exists(record) && !Files.exists(pending));
            System.out.println(checks+" update cache checks passed");
        }finally{
            Files.deleteIfExists(pending);Files.deleteIfExists(record);
            Files.deleteIfExists(file.toPath());Files.delete(dir);
        }
    }
}
