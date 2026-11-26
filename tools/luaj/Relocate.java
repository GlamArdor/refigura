import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarEntry;
import java.util.jar.JarInputStream;
import java.util.jar.JarOutputStream;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.commons.ClassRemapper;
import org.objectweb.asm.commons.Remapper;

/**
 * Moves LuaJ and BCEL into Figura's own packages: org.luaj.vm2 -> org.figuramc.luaj.vm2,
 * org.apache.bcel -> org.figuramc.bcel. Other mods ship their own unrelocated copies (Axiom 6.1.5 has both), and
 * in the game classes of one name came from whichever jar the loader met first: our patched DebugLib was Axiom's,
 * NoSuchMethodError, and no avatar could be built. Class references and string constants naming the classes
 * (LuaJC writes class names into the bytecode it generates) are both moved.
 *
 * usage: java -cp asm.jar;asm-commons.jar Relocate.java in.jar out.jar
 */
public class Relocate {
	static final String[][] MOVES = {
		{"org/luaj/vm2/", "org/figuramc/luaj/vm2/"},
		{"org/apache/bcel/", "org/figuramc/bcel/"},
	};

	static String move(String s) {
		if (s == null)
			return null;
		for (String[] m : MOVES) {
			if (s.contains(m[0]))
				s = s.replace(m[0], m[1]);
			String dotFrom = m[0].replace('/', '.'), dotTo = m[1].replace('/', '.');
			if (s.contains(dotFrom))
				s = s.replace(dotFrom, dotTo);
		}
		return s;
	}

	public static void main(String[] args) throws Exception {
		Remapper remapper = new Remapper() {
			@Override
			public String map(String internalName) {
				return move(internalName);
			}

			@Override
			public Object mapValue(Object value) {
				return value instanceof String s ? move(s) : super.mapValue(value);
			}
		};
		try (JarInputStream in = new JarInputStream(Files.newInputStream(Path.of(args[0])));
			 OutputStream file = Files.newOutputStream(Path.of(args[1]));
			 JarOutputStream out = in.getManifest() == null ? new JarOutputStream(file) : new JarOutputStream(file, in.getManifest())) {
			JarEntry entry;
			while ((entry = in.getNextJarEntry()) != null) {
				if (entry.isDirectory())
					continue;
				byte[] data = in.readAllBytes();
				String name = entry.getName();
				if (name.endsWith(".class")) {
					ClassReader reader = new ClassReader(data);
					ClassWriter writer = new ClassWriter(0);
					reader.accept(new ClassRemapper(writer, remapper), 0);
					data = writer.toByteArray();
					name = move(name);
				} else if (name.startsWith("META-INF/services/")) {
					name = move(name);
					data = move(new String(data, java.nio.charset.StandardCharsets.UTF_8)).getBytes(java.nio.charset.StandardCharsets.UTF_8);
				} else if (name.startsWith("META-INF/") && (name.endsWith(".SF") || name.endsWith(".RSA") || name.endsWith(".DSA"))) {
					continue; // signatures no longer match
				} else {
					name = move(name);
				}
				out.putNextEntry(new JarEntry(name));
				out.write(data);
				out.closeEntry();
			}
		}
	}
}
