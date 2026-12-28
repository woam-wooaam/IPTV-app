import java.io.*; import java.nio.file.*; import java.util.*; import java.util.zip.*;
import org.objectweb.asm.*;
/** Adds declarations of newer public Android APIs (compile-time only) to an older android.jar. */
public class AugmentJar implements Opcodes {
  public static void main(String[] a) throws Exception {
    Map<String,List<String[]>> add=new HashMap<>();
    for(String l:Files.readAllLines(Paths.get(a[2]))){ if(l.trim().isEmpty())continue; String[] p=l.split(" ",5); add.computeIfAbsent(p[1],k->new ArrayList<>()).add(p);}
    try(ZipFile z=new ZipFile(a[0]); ZipOutputStream o=new ZipOutputStream(new FileOutputStream(a[1]))){
      for(Enumeration<? extends ZipEntry> e=z.entries();e.hasMoreElements();){ ZipEntry n=e.nextElement(); if(!n.getName().endsWith(".class"))continue;
        byte[] b; try(InputStream i=z.getInputStream(n)){b=i.readAllBytes();}
        List<String[]> l=add.remove(n.getName().substring(0,n.getName().length()-6));
        if(l!=null){ ClassReader r=new ClassReader(b); ClassWriter w=new ClassWriter(r,0); Set<String> have=new HashSet<>();
          r.accept(new ClassVisitor(ASM9,w){
            public FieldVisitor visitField(int x,String nm,String d,String s,Object v){have.add(nm);return super.visitField(x,nm,d,s,v);}
            public MethodVisitor visitMethod(int x,String nm,String d,String s,String[] ex){have.add(nm+d);return super.visitMethod(x,nm,d,s,ex);}
            public void visitEnd(){ for(String[] p:l) switch(p[0]){
              case "F": if(have.contains(p[2]))break; boolean s=p[3].equals("S"); super.visitField(ACC_PUBLIC|ACC_STATIC|ACC_FINAL,p[2],s?"Ljava/lang/String;":"I",null,s?(Object)p[4]:(Object)Integer.valueOf(p[4])).visitEnd(); break;
              case "E": super.visitField(ACC_PUBLIC|ACC_STATIC|ACC_FINAL|ACC_ENUM,p[2],"L"+p[1]+";",null,null).visitEnd(); break;
              case "S": MethodVisitor sm=super.visitMethod(ACC_PUBLIC|ACC_STATIC,p[2],p[3],null,null); sm.visitCode(); sm.visitInsn(ACONST_NULL); sm.visitInsn(ATHROW); sm.visitMaxs(1,8); sm.visitEnd(); break;
              case "V": super.visitField(ACC_PUBLIC,p[2],p[3],null,null).visitEnd(); break;
              case "N": super.visitInnerClass(p[2],p[1],p[3],ACC_PUBLIC|ACC_STATIC|ACC_FINAL); break;
              case "A": super.visitMethod(ACC_PUBLIC|ACC_ABSTRACT,p[2],p[3],null,null).visitEnd(); break;
              case "M": if(have.contains(p[2]+p[3])){System.err.println("present: "+String.join(" ",p));break;} MethodVisitor m=super.visitMethod(ACC_PUBLIC,p[2],p[3],null,null); m.visitCode(); m.visitInsn(ACONST_NULL); m.visitInsn(ATHROW); m.visitMaxs(1,12); m.visitEnd(); break; }
              super.visitEnd(); }
          },0); b=w.toByteArray(); }
        o.putNextEntry(new ZipEntry(n.getName())); o.write(b); o.closeEntry(); }
    }
    if(!add.isEmpty()) System.err.println("NOT FOUND: "+add.keySet());
  }
}
