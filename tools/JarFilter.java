import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;

/** Rewrites a jar, dropping entries whose path starts with one of the given prefixes. */
public final class JarFilter {
    public static void main(String[] args) throws Exception {
        String source = args[0];
        String target = args[1];
        List<String> prefixes = new ArrayList<>();
        for (int i = 2; i < args.length; i++) {
            prefixes.add(args[i].replace('\\', '/'));
        }
        byte[] buffer = new byte[1 << 16];
        try (ZipFile zip = new ZipFile(source);
             ZipOutputStream out = new ZipOutputStream(new FileOutputStream(target))) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                boolean skip = false;
                for (String prefix : prefixes) {
                    if (name.startsWith(prefix)) {
                        skip = true;
                        break;
                    }
                }
                if (skip) {
                    continue;
                }
                ZipEntry copy = new ZipEntry(name);
                if (entry.getTime() != -1L) {
                    copy.setTime(entry.getTime());
                }
                out.putNextEntry(copy);
                try (InputStream in = zip.getInputStream(entry)) {
                    int read;
                    while ((read = in.read(buffer)) > 0) {
                        out.write(buffer, 0, read);
                    }
                }
                out.closeEntry();
            }
        }
    }
}
