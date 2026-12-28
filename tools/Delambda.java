import java.io.*; import java.nio.file.*; import java.util.*; import java.util.stream.*;
import org.objectweb.asm.*;
/**
 * Rewrites invokedynamic lambdas into plain classes so the app runs on Android 7 (API 24).
 *
 * Also calls the methods of Object on Object. Since Java 18, javac writes x.equals(y) as a call to the interface when x has an interface type.
 * Android 11 and earlier do not look there for methods of Object: they run whatever method stands at that number, and the app crashes far away.
 */
public class Delambda implements Opcodes {
  static int count, objects;
  static final Set<String> OBJECT=new HashSet<>(Arrays.asList("equals(Ljava/lang/Object;)Z","hashCode()I","toString()Ljava/lang/String;","getClass()Ljava/lang/Class;","notify()V","notifyAll()V","wait()V","wait(J)V","wait(JI)V"));
  public static void main(String[] a) throws Exception {
    Path in=Paths.get(a[0]); List<Path> fs; try(Stream<Path> s=Files.walk(in)){fs=s.filter(p->p.toString().endsWith(".class")).collect(Collectors.toList());}
    for(Path f:fs){ byte[] b=Files.readAllBytes(f); ClassReader r=new ClassReader(b); String[] self={null}; boolean[] changed={false}; int[] n={0}; int[] acc={0}; Set<String> opened=new HashSet<>();
      // Private methods of this class that a lambda or method reference calls: they must become visible to the generated class.
      Set<String> open=new HashSet<>();
      r.accept(new ClassVisitor(ASM9){ String me; public void visit(int v,int ac,String nm,String s,String su,String[] i){me=nm;}
        public MethodVisitor visitMethod(int ac,String nm,String d,String s,String[] ex){ return new MethodVisitor(ASM9){ public void visitInvokeDynamicInsn(String m,String de,Handle bsm,Object... ba){ if(ba.length>1&&ba[1] instanceof Handle){Handle h=(Handle)ba[1]; if(h.getOwner().equals(me)) open.add(h.getName()+h.getDesc());} } }; } },0);
      ClassWriter w=new ClassWriter(0);
      r.accept(new ClassVisitor(ASM9,w){
        public void visit(int v,int ac,String nm,String s,String su,String[] i){self[0]=nm;acc[0]=ac;super.visit(v,ac,nm,s,su,i);}
        public MethodVisitor visitMethod(int ac,String nm,String d,String s,String[] ex){
          boolean lam=open.contains(nm+d)&&(ac&ACC_PRIVATE)!=0;
          if(lam) opened.add(nm+d);
          if(lam){ ac&=~ACC_PRIVATE; if((acc[0]&ACC_INTERFACE)!=0) ac|=ACC_PUBLIC; else if((ac&ACC_STATIC)==0&&!nm.equals("<init>")) ac|=ACC_FINAL; }
          return new MethodVisitor(ASM9,super.visitMethod(ac,nm,d,s,ex)){
            public void visitMethodInsn(int op,String o,String m,String de,boolean itf){ if(op==INVOKESPECIAL&&o.equals(self[0])&&!m.equals("<init>")&&open.contains(m+de)&&!itf) op=INVOKEVIRTUAL;
              if(op==INVOKEINTERFACE&&OBJECT.contains(m+de)){ op=INVOKEVIRTUAL; o="java/lang/Object"; itf=false; changed[0]=true; objects++; }
              super.visitMethodInsn(op,o,m,de,itf); }
            public void visitInvokeDynamicInsn(String m,String de,Handle bsm,Object... ba){
              if(!bsm.getOwner().equals("java/lang/invoke/LambdaMetafactory")) throw new RuntimeException("indy "+bsm+" in "+self[0]);
              if(!bsm.getName().equals("metafactory")) throw new RuntimeException("altMetafactory in "+self[0]);
              String cn=self[0]+"$$L"+(n[0]++); count++;
              gen(in,cn,m,de,(Type)ba[0],(Handle)ba[1],(Type)ba[2],self[0]);
              super.visitMethodInsn(INVOKESTATIC,cn,"make",de,false);
            } }; }
      },0);
      if(n[0]>0||changed[0]) Files.write(f,w.toByteArray()); }
    System.out.println("lambdas rewritten: "+count+", calls to Object corrected: "+objects);
    check(in);
  }
  /** Stops the build rather than letting such a call through. */
  static void check(Path in) throws IOException { List<Path> fs; try(Stream<Path> s=Files.walk(in)){fs=s.filter(p->p.toString().endsWith(".class")).collect(Collectors.toList());}
    for(Path f:fs) new ClassReader(Files.readAllBytes(f)).accept(new ClassVisitor(ASM9){ public MethodVisitor visitMethod(int ac,String nm,String d,String s,String[] ex){ return new MethodVisitor(ASM9){
      public void visitMethodInsn(int op,String o,String m,String de,boolean itf){ if(op==INVOKEINTERFACE&&OBJECT.contains(m+de)) throw new RuntimeException("appel d'interface vers Object : "+f+" "+nm+" -> "+o+"."+m); } }; } },0);
  }
  static void gen(Path out,String cn,String m,String fac,Type sam,Handle h,Type inst,String host){ try{
    ClassWriter w=new ClassWriter(ClassWriter.COMPUTE_MAXS); String itf=Type.getReturnType(fac).getInternalName(); Type[] cap=Type.getArgumentTypes(fac);
    w.visit(V1_8,ACC_FINAL|ACC_SUPER|ACC_SYNTHETIC,cn,null,"java/lang/Object",new String[]{itf});
    for(int i=0;i<cap.length;i++) w.visitField(ACC_PRIVATE|ACC_FINAL,"c"+i,cap[i].getDescriptor(),null,null).visitEnd();
    String cd=Type.getMethodDescriptor(Type.VOID_TYPE,cap);
    MethodVisitor c=w.visitMethod(0,"<init>",cd,null,null); c.visitCode(); c.visitVarInsn(ALOAD,0); c.visitMethodInsn(INVOKESPECIAL,"java/lang/Object","<init>","()V",false);
    int s=1; for(int i=0;i<cap.length;i++){c.visitVarInsn(ALOAD,0);c.visitVarInsn(cap[i].getOpcode(ILOAD),s);s+=cap[i].getSize();c.visitFieldInsn(PUTFIELD,cn,"c"+i,cap[i].getDescriptor());}
    c.visitInsn(RETURN);c.visitMaxs(0,0);c.visitEnd();
    MethodVisitor k=w.visitMethod(ACC_STATIC,"make",fac,null,null);k.visitCode();k.visitTypeInsn(NEW,cn);k.visitInsn(DUP); s=0; for(Type t:cap){k.visitVarInsn(t.getOpcode(ILOAD),s);s+=t.getSize();}
    k.visitMethodInsn(INVOKESPECIAL,cn,"<init>",cd,false);k.visitInsn(ARETURN);k.visitMaxs(0,0);k.visitEnd();
    MethodVisitor v=w.visitMethod(ACC_PUBLIC,m,sam.getDescriptor(),null,null);v.visitCode();
    int tag=h.getTag(); boolean ctor=tag==H_NEWINVOKESPECIAL; if(ctor){v.visitTypeInsn(NEW,h.getOwner());v.visitInsn(DUP);}
    // types expected by the implementation, receiver first when it is an instance method
    List<Type> want=new ArrayList<>(); if(tag==H_INVOKEVIRTUAL||tag==H_INVOKEINTERFACE||tag==H_INVOKESPECIAL) want.add(Type.getObjectType(h.getOwner()));
    want.addAll(Arrays.asList(Type.getArgumentTypes(h.getDesc())));
    int idx=0; for(int i=0;i<cap.length;i++){v.visitVarInsn(ALOAD,0);v.visitFieldInsn(GETFIELD,cn,"c"+i,cap[i].getDescriptor());idx++;}
    Type[] st=sam.getArgumentTypes(), it=inst.getArgumentTypes(); s=1;
    for(int i=0;i<st.length;i++){v.visitVarInsn(st[i].getOpcode(ILOAD),s);s+=st[i].getSize(); conv(v,st[i],it[i],want.get(idx++));}
    int op=tag==H_INVOKESTATIC?INVOKESTATIC:tag==H_INVOKEINTERFACE?INVOKEINTERFACE:ctor?INVOKESPECIAL:INVOKEVIRTUAL;
    if(op==INVOKEINTERFACE&&OBJECT.contains(h.getName()+h.getDesc())) v.visitMethodInsn(INVOKEVIRTUAL,"java/lang/Object",h.getName(),h.getDesc(),false);
    else v.visitMethodInsn(op,h.getOwner(),h.getName(),h.getDesc(),h.isInterface());
    Type rr=ctor?Type.getObjectType(h.getOwner()):Type.getReturnType(h.getDesc()), sr=sam.getReturnType();
    if(sr==Type.VOID_TYPE){ if(rr.getSize()==1)v.visitInsn(POP); else if(rr.getSize()==2)v.visitInsn(POP2); }
    else conv(v,rr,rr,sr);
    v.visitInsn(sr.getOpcode(IRETURN)); v.visitMaxs(0,0);v.visitEnd(); w.visitEnd();
    Files.write(out.resolve(cn+".class"),w.toByteArray());
  }catch(IOException e){throw new UncheckedIOException(e);} }
  static boolean prim(Type t){return t.getSort()<Type.ARRAY;}
  static final Map<String,String[]> BOX=new HashMap<>(); static{
    BOX.put("I",new String[]{"java/lang/Integer","intValue"});BOX.put("J",new String[]{"java/lang/Long","longValue"});BOX.put("Z",new String[]{"java/lang/Boolean","booleanValue"});
    BOX.put("F",new String[]{"java/lang/Float","floatValue"});BOX.put("D",new String[]{"java/lang/Double","doubleValue"}); }
  static void conv(MethodVisitor v,Type from,Type mid,Type to){
    if(prim(from)&&prim(to)){ if(!from.equals(to)) throw new RuntimeException("prim conv "+from+to); return; }
    if(prim(from)){String[] b=BOX.get(from.getDescriptor());v.visitMethodInsn(INVOKESTATIC,b[0],"valueOf","("+from.getDescriptor()+")L"+b[0]+";",false);return;}
    if(prim(to)){String[] b=BOX.get(to.getDescriptor());v.visitTypeInsn(CHECKCAST,b[0]);v.visitMethodInsn(INVOKEVIRTUAL,b[0],b[1],"()"+to.getDescriptor(),false);return;}
    if(!from.equals(mid)) v.visitTypeInsn(CHECKCAST,mid.getInternalName());
    if(!mid.equals(to)&&!to.getInternalName().equals("java/lang/Object")) v.visitTypeInsn(CHECKCAST,to.getInternalName());
  }
}
