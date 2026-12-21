import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import java.util.zip.*;

public class VerifyPackage {
    static String digest(InputStream stream) throws Exception {
        try(stream) {
            MessageDigest hash=MessageDigest.getInstance("SHA-256");
            stream.transferTo(new DigestOutputStream(OutputStream.nullOutputStream(),hash));
            return HexFormat.of().formatHex(hash.digest());
        }
    }
    public static void main(String[] args) throws Exception {
        if(args.length!=2) throw new IllegalArgumentException("JAR and trusted inventory required");
        Path binary=Path.of(args[0]);
        var approved=Files.readAllLines(Path.of(args[1]));
        var actual=new TreeMap<String,String>();
        var files=new TreeMap<String,String>();
        try(var jar=new ZipFile(binary.toFile())){
            for(var entry:Collections.list(jar.entries())){
                if(entry.isDirectory()) continue;
                var name=entry.getName();
                if(name.contains("..") || name.startsWith("/") || files.containsKey(name)
                    || name.matches(".*(application-test.yml|test.env|Test.class|IT.class|[.]pem|[.]p12|[.]jks)$"))
                    throw new IllegalStateException("Unexpected entry: "+name);
                String hash=digest(jar.getInputStream(entry));
                files.put(name,hash);
                if(name.startsWith("BOOT-INF/lib/")) actual.put(name,hash+"  "+name);
            }
        }
        if(actual.isEmpty() || !approved.equals(List.copyOf(actual.values())))
            throw new IllegalStateException("Dependency inventory differs from baseline");
        for(String required:List.of("studio/custody/security/ProductionGuard.class",
            "studio/custody/core/AuditArchive.class","db/migration/V5__AppendOnly.class",
            "db/migration/V4__controls.sql","studio/custody/core/Dispatcher.class"))
            if(!files.containsKey("BOOT-INF/classes/"+required)) throw new IllegalStateException(required);
        System.out.println(digest(Files.newInputStream(binary))+"  "+binary.getFileName());
        System.out.println("Verified libraries: "+actual.size());
        files.forEach((n,h)->System.out.println(h+"  "+n));
    }
}
