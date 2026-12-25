package io.combatturbo.agent.ai;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.invoke.*;
import java.lang.reflect.Field;
import java.util.*;
/** One sidecar per D. No evaluator is called while holding the sidecar monitor. */
@SuppressWarnings({"rawtypes","unchecked"})
public sealed class ThreatMemo permits ExclusiveThreatMemo {
    public static final String SKIP_LOOKUP_PROP="combatturbo.ai.threatMemoSkipLookup";
    public static final String EXCLUSIVE_PROP="combatturbo.ai.exclusiveThreatMemo";
    private static final boolean DEFAULT_SKIP_LOOKUP=Boolean.parseBoolean(System.getProperty(SKIP_LOOKUP_PROP,"true"));
    private static final boolean DEFAULT_EXCLUSIVE=Boolean.parseBoolean(System.getProperty(EXCLUSIVE_PROP,"true"));
    public static ThreatMemo createDefault(Class<?> d,Class<?> ship,Class<?> record,boolean newer){
    return DEFAULT_EXCLUSIVE?new ExclusiveThreatMemo(d,ship,record,newer):new ThreatMemo(d,ship,record,newer);
    }
    public static final int LEASE_HIT=0,LEASE_MISS=1,LEASE_FALLBACK=2,LEASE_SKIP_LOOKUP=3;
    public interface RecordOps {
    Object create();
    void reset(Object rec);
    void clearTarget(Object rec);
    void store(Object rec, Object[] targets, boolean[] flags, float[] vals, int idx);
    void read(Object rec, Object[] targets, boolean[] flags, float[] vals, int idx);
    void copy(Object src, Object dst);
    }
    private static final byte[] HIDDEN_OPS_BYTES = buildHiddenOpsTemplate();
    private static final ClassValue<Struct> LAYOUT=new ClassValue<>(){
    protected Struct computeValue(Class<?> record){
    try{return new Struct(record);}catch(Throwable e){throw new IllegalStateException(e);}
    }
    };
    private static final class Struct {
    final boolean newer;
    final Class<?> ship;
    final RecordOps ops;
    Struct(Class<?> record)throws Throwable{
    Field t;
    try{t=record.getDeclaredField("null");}catch(NoSuchFieldException rc8){t=record.getDeclaredField("\u00f400000");}
    newer=t.getName().equals("null");ship=t.getType();
    var l=MethodHandles.privateLookupIn(record,MethodHandles.lookup());
    var obj2obj=MethodType.methodType(Object.class,Object.class);
    var objObjV=MethodType.methodType(void.class,Object.class,Object.class);
    var obj2z=MethodType.methodType(boolean.class,Object.class);
    var objZV=MethodType.methodType(void.class,Object.class,boolean.class);
    var obj2f=MethodType.methodType(float.class,Object.class);
    var objFV=MethodType.methodType(void.class,Object.class,float.class);
    MethodHandle ctor=l.findConstructor(record,MethodType.methodType(void.class)).asType(MethodType.methodType(Object.class));
    Field flagF=record.getDeclaredField(newer?"class":"\u00d500000");
    if(flagF.getType()!=boolean.class)throw new NoSuchFieldException(flagF.getName());
    String[] fNames={"\u00d400000","o00000",newer?"\u00d600000":"return",newer?"\u00d300000":"Object","\u00d800000",newer?"new":"\u00d200000"};
    List<MethodHandle> handles=new ArrayList<>(17);
    handles.add(ctor);
    handles.add(l.unreflectGetter(t).asType(obj2obj));
    handles.add(l.unreflectSetter(t).asType(objObjV));
    handles.add(l.unreflectGetter(flagF).asType(obj2z));
    handles.add(l.unreflectSetter(flagF).asType(objZV));
    Field[] ffs=new Field[6];
    for(int i=0;i<6;i++){
    ffs[i]=record.getDeclaredField(fNames[i]);
    if(ffs[i].getType()!=float.class)throw new NoSuchFieldException(fNames[i]);
    handles.add(l.unreflectGetter(ffs[i]).asType(obj2f));
    }
    for(int i=0;i<6;i++){
    handles.add(l.unreflectSetter(ffs[i]).asType(objFV));
    }
    Class<?> hc=MethodHandles.lookup().defineHiddenClassWithClassData(HIDDEN_OPS_BYTES,handles,true).lookupClass();
    ops=(RecordOps)hc.getDeclaredConstructor().newInstance();
    }
    }
    private static byte[] buildHiddenOpsTemplate(){
    try{
    String thisInt="io/combatturbo/agent/ai/ThreatMemo$$HiddenOps";
    String opsInt=RecordOps.class.getName().replace('.','/');
    String mhInt="java/lang/invoke/MethodHandles";
    String luDesc="Ljava/lang/invoke/MethodHandles$Lookup;";
    String mhCls="java/lang/invoke/MethodHandle";
    String mhDesc="L"+mhCls+";";
    List<byte[]> cp=new ArrayList<>();
    Map<String,Integer> utfMap=new HashMap<>();
    class CP {
    int utf(String s)throws IOException{
    Integer x=utfMap.get(s);if(x!=null)return x;
    var b=new ByteArrayOutputStream();var d=new DataOutputStream(b);
    d.writeByte(1);d.writeUTF(s);cp.add(b.toByteArray());
    int id=cp.size();utfMap.put(s,id);return id;
    }
    int cls(String s)throws IOException{int u=utf(s);cp.add(new byte[]{7,(byte)(u>>8),(byte)u});return cp.size();}
    int nat(String n,String t)throws IOException{int a=utf(n),b=utf(t);cp.add(new byte[]{12,(byte)(a>>8),(byte)a,(byte)(b>>8),(byte)b});return cp.size();}
    int fref(int c,String n,String t)throws IOException{int nt=nat(n,t);cp.add(new byte[]{9,(byte)(c>>8),(byte)c,(byte)(nt>>8),(byte)nt});return cp.size();}
    int mref(int c,String n,String t)throws IOException{int nt=nat(n,t);cp.add(new byte[]{10,(byte)(c>>8),(byte)c,(byte)(nt>>8),(byte)nt});return cp.size();}
    int flt(float v){int bits=Float.floatToRawIntBits(v);cp.add(new byte[]{4,(byte)(bits>>24),(byte)(bits>>16),(byte)(bits>>8),(byte)bits});return cp.size();}
    int str(String s)throws IOException{int u=utf(s);cp.add(new byte[]{8,(byte)(u>>8),(byte)u});return cp.size();}
    }
    CP c=new CP();
    int cThis=c.cls(thisInt),cObj=c.cls("java/lang/Object"),cOps=c.cls(opsInt),cMhs=c.cls(mhInt),cMh=c.cls(mhCls),cClass=c.cls("java/lang/Class");
    int mObjInit=c.mref(cObj,"<init>","()V");
    int mLookup=c.mref(cMhs,"lookup","()"+luDesc);
    int mClassDataAt=c.mref(cMhs,"classDataAt","("+luDesc+"Ljava/lang/String;Ljava/lang/Class;I)Ljava/lang/Object;");
    int sUnderscore=c.str("_");
    int k1000=c.flt(1000f);
    int[] fh=new int[17],fn=new int[17];
    int uMhDesc=c.utf(mhDesc);
    for(int i=0;i<17;i++){
    String nm="H"+i;
    fn[i]=c.utf(nm);
    fh[i]=c.fref(cThis,nm,mhDesc);
    }
    int mInvCtor=c.mref(cMh,"invokeExact","()Ljava/lang/Object;");
    int mInvGetT=c.mref(cMh,"invokeExact","(Ljava/lang/Object;)Ljava/lang/Object;");
    int mInvSetT=c.mref(cMh,"invokeExact","(Ljava/lang/Object;Ljava/lang/Object;)V");
    int mInvGetZ=c.mref(cMh,"invokeExact","(Ljava/lang/Object;)Z");
    int mInvSetZ=c.mref(cMh,"invokeExact","(Ljava/lang/Object;Z)V");
    int mInvGetF=c.mref(cMh,"invokeExact","(Ljava/lang/Object;)F");
    int mInvSetF=c.mref(cMh,"invokeExact","(Ljava/lang/Object;F)V");
    int uCode=c.utf("Code");
    int nClinit=c.utf("<clinit>"),nInit=c.utf("<init>"),dInit=c.utf("()V");
    int nCreate=c.utf("create"),dCreate=c.utf("()Ljava/lang/Object;");
    int nReset=c.utf("reset"),dObjV=c.utf("(Ljava/lang/Object;)V");
    int nClearT=c.utf("clearTarget");
    int nStore=c.utf("store"),dTab=c.utf("(Ljava/lang/Object;[Ljava/lang/Object;[Z[FI)V");
    int nRead=c.utf("read");
    int nCopy=c.utf("copy"),dCopy=c.utf("(Ljava/lang/Object;Ljava/lang/Object;)V");
    var out=new ByteArrayOutputStream();var d=new DataOutputStream(out);
    d.writeInt(0xCAFEBABE);d.writeShort(0);d.writeShort(55); // Java 11 straight-line code (0 branches -> 0 StackMapTable frames needed!)
    d.writeShort(cp.size()+1);for(byte[] e:cp)d.write(e);
    d.writeShort(0x0031);
    d.writeShort(cThis);d.writeShort(cObj);
    d.writeShort(1);d.writeShort(cOps);
    d.writeShort(17);
    for(int i=0;i<17;i++){
    d.writeShort(0x001a); // private static final
    d.writeShort(fn[i]);d.writeShort(uMhDesc);d.writeShort(0);
    }
    d.writeShort(8); // <clinit>, <init>, + 6 RecordOps methods
    class MW {
    void write(int acc,int nameIdx,int descIdx,int maxStack,int maxLocals,byte[] code)throws IOException{
    d.writeShort(acc);
    d.writeShort(nameIdx);d.writeShort(descIdx);
    d.writeShort(1);d.writeShort(uCode);
    d.writeInt(12+code.length);
    d.writeShort(maxStack);d.writeShort(maxLocals);
    d.writeInt(code.length);d.write(code);
    d.writeShort(0);d.writeShort(0);
    }
    }
    MW mw=new MW();
    {
    var cb=new ByteArrayOutputStream();var cd=new DataOutputStream(cb);
    cd.writeByte(0xb8);cd.writeShort(mLookup);cd.writeByte(0x4b); // astore_0 (Lookup)
    for(int i=0;i<17;i++){
    cd.writeByte(0x2a); // aload_0
    cd.writeByte(0x13);cd.writeShort(sUnderscore); // ldc_w "_"
    cd.writeByte(0x13);cd.writeShort(cMh); // ldc_w MethodHandle.class
    cd.writeByte(0x10);cd.writeByte(i); // bipush i
    cd.writeByte(0xb8);cd.writeShort(mClassDataAt);
    cd.writeByte(0xc0);cd.writeShort(cMh); // checkcast MethodHandle
    cd.writeByte(0xb3);cd.writeShort(fh[i]); // putstatic H_i
    }
    cd.writeByte(0xb1);
    mw.write(0x0008,nClinit,dInit,4,1,cb.toByteArray());
    }
    mw.write(0x0001,nInit,dInit,1,1,new byte[]{0x2a,(byte)0xb7,(byte)(mObjInit>>8),(byte)mObjInit,(byte)0xb1});
    mw.write(0x0011,nCreate,dCreate,2,1,new byte[]{(byte)0xb2,(byte)(fh[0]>>8),(byte)fh[0],(byte)0xb6,(byte)(mInvCtor>>8),(byte)mInvCtor,(byte)0xb0});
    {
    var cb=new ByteArrayOutputStream();var cd=new DataOutputStream(cb);
    cd.writeByte(0xb2);cd.writeShort(fh[2]);cd.writeByte(0x2b);cd.writeByte(0x01);cd.writeByte(0xb6);cd.writeShort(mInvSetT);
    cd.writeByte(0xb2);cd.writeShort(fh[4]);cd.writeByte(0x2b);cd.writeByte(0x04);cd.writeByte(0xb6);cd.writeShort(mInvSetZ);
    for(int k=0;k<6;k++){
    cd.writeByte(0xb2);cd.writeShort(fh[11+k]);cd.writeByte(0x2b);
    if(k==3){cd.writeByte(0x13);cd.writeShort(k1000);}else cd.writeByte(0x0b);
    cd.writeByte(0xb6);cd.writeShort(mInvSetF);
    }
    cd.writeByte(0xb1);
    mw.write(0x0011,nReset,dObjV,3,2,cb.toByteArray());
    }
    mw.write(0x0011,nClearT,dObjV,3,2,new byte[]{(byte)0xb2,(byte)(fh[2]>>8),(byte)fh[2],0x2b,0x01,(byte)0xb6,(byte)(mInvSetT>>8),(byte)mInvSetT,(byte)0xb1});
    {
    var cb=new ByteArrayOutputStream();var cd=new DataOutputStream(cb);
    cd.writeByte(0x2c);cd.writeByte(0x15);cd.writeByte(5);cd.writeByte(0xb2);cd.writeShort(fh[1]);cd.writeByte(0x2b);cd.writeByte(0xb6);cd.writeShort(mInvGetT);cd.writeByte(0x53);
    cd.writeByte(0x2d);cd.writeByte(0x15);cd.writeByte(5);cd.writeByte(0xb2);cd.writeShort(fh[3]);cd.writeByte(0x2b);cd.writeByte(0xb6);cd.writeShort(mInvGetZ);cd.writeByte(0x54);
    cd.writeByte(0x15);cd.writeByte(5);cd.writeByte(0x10);cd.writeByte(6);cd.writeByte(0x68);cd.writeByte(0x36);cd.writeByte(6);
    for(int k=0;k<6;k++){
    cd.writeByte(0x19);cd.writeByte(4);
    cd.writeByte(0x15);cd.writeByte(6);
    if(k>0){cd.writeByte(0x10);cd.writeByte(k);cd.writeByte(0x60);}
    cd.writeByte(0xb2);cd.writeShort(fh[5+k]);cd.writeByte(0x2b);cd.writeByte(0xb6);cd.writeShort(mInvGetF);
    cd.writeByte(0x51);
    }
    cd.writeByte(0xb1);
    mw.write(0x0011,nStore,dTab,5,7,cb.toByteArray());
    }
    {
    var cb=new ByteArrayOutputStream();var cd=new DataOutputStream(cb);
    cd.writeByte(0xb2);cd.writeShort(fh[2]);cd.writeByte(0x2b);cd.writeByte(0x2c);cd.writeByte(0x15);cd.writeByte(5);cd.writeByte(0x32);cd.writeByte(0xb6);cd.writeShort(mInvSetT);
    cd.writeByte(0xb2);cd.writeShort(fh[4]);cd.writeByte(0x2b);cd.writeByte(0x2d);cd.writeByte(0x15);cd.writeByte(5);cd.writeByte(0x33);cd.writeByte(0xb6);cd.writeShort(mInvSetZ);
    cd.writeByte(0x15);cd.writeByte(5);cd.writeByte(0x10);cd.writeByte(6);cd.writeByte(0x68);cd.writeByte(0x36);cd.writeByte(6);
    for(int k=0;k<6;k++){
    cd.writeByte(0xb2);cd.writeShort(fh[11+k]);cd.writeByte(0x2b);
    cd.writeByte(0x19);cd.writeByte(4);cd.writeByte(0x15);cd.writeByte(6);
    if(k>0){cd.writeByte(0x10);cd.writeByte(k);cd.writeByte(0x60);}
    cd.writeByte(0x30);
    cd.writeByte(0xb6);cd.writeShort(mInvSetF);
    }
    cd.writeByte(0xb1);
    mw.write(0x0011,nRead,dTab,5,7,cb.toByteArray());
    }
    {
    var cb=new ByteArrayOutputStream();var cd=new DataOutputStream(cb);
    cd.writeByte(0xb2);cd.writeShort(fh[2]);cd.writeByte(0x2c);cd.writeByte(0xb2);cd.writeShort(fh[1]);cd.writeByte(0x2b);cd.writeByte(0xb6);cd.writeShort(mInvGetT);cd.writeByte(0xb6);cd.writeShort(mInvSetT);
    cd.writeByte(0xb2);cd.writeShort(fh[4]);cd.writeByte(0x2c);cd.writeByte(0xb2);cd.writeShort(fh[3]);cd.writeByte(0x2b);cd.writeByte(0xb6);cd.writeShort(mInvGetZ);cd.writeByte(0xb6);cd.writeShort(mInvSetZ);
    for(int k=0;k<6;k++){
    cd.writeByte(0xb2);cd.writeShort(fh[11+k]);cd.writeByte(0x2c);cd.writeByte(0xb2);cd.writeShort(fh[5+k]);cd.writeByte(0x2b);cd.writeByte(0xb6);cd.writeShort(mInvGetF);cd.writeByte(0xb6);cd.writeShort(mInvSetF);
    }
    cd.writeByte(0xb1);
    mw.write(0x0011,nCopy,dCopy,4,3,cb.toByteArray());
    }
    d.writeShort(0);
    return out.toByteArray();
    }catch(IOException e){throw new AssertionError(e);}
    }
    private final boolean optimize,skipLookup; private int busyHash,busySlot=-1;
    private final Class<?> stockD,ship;private final Struct s;private final RecordOps ops;
    private Object[] keys,targets;
    private boolean[] flags;
    private float[] vals;
    private int[] epochs;private int epoch=1,count;
    private Object scratch,busyOutput,busyKey;private Thread busyThread;
    private boolean scratchInUse,busy,revoked,vanillaDirty;
    private static final class Fallback {
    final Thread thread=Thread.currentThread();final Object out,key;Fallback next;
    Fallback(Object o,Object k,Fallback n){out=o;key=k;next=n;}
    }
    private Fallback fallback;
    public ThreatMemo(Class<?> d,Class<?> ship,Class<?> record,boolean newer){
    this(d,ship,record,newer,true,DEFAULT_SKIP_LOOKUP);
    }
    ThreatMemo(Class<?> d,Class<?> ship,Class<?> record,boolean newer,boolean optimize){
    this(d,ship,record,newer,optimize,DEFAULT_SKIP_LOOKUP);
    }
    ThreatMemo(Class<?> d,Class<?> ship,Class<?> record,boolean newer,boolean optimize,boolean skipLookup){
    this.optimize=optimize;this.skipLookup=skipLookup;this.stockD=d;this.ship=ship;
    s=LAYOUT.get(record);
    if(s.newer!=newer||s.ship!=ship)throw new IllegalStateException("unexpected threat record layout");
    this.ops=s.ops;
    if(!skipLookup)initTable();
    }
    private void initTable(){
    keys=new Object[32];targets=new Object[32];flags=new boolean[32];
    vals=new float[32*6];epochs=new int[32];
    }
    private void ensureTable(){if(keys==null)initTable();}
    public boolean isSkipLookup(){return skipLookup;}
    private Object create(){return ops.create();}
    private static int mix(Object k){int h=System.identityHashCode(k);return h^(h>>>16);}
    private int slot(Object key){return slot(key,mix(key));}
    private int slot(Object key,int hash){int mask=keys.length-1,i=hash&mask;while(epochs[i]==epoch&&keys[i]!=key)i=(i+1)&mask;return i;}
    private void read(int i,Object out){ops.read(out,targets,flags,vals,i);}
    private void copy(Object src,Object dst){ops.copy(src,dst);}
    private void grow(){
    int oldCap=keys.length,n=oldCap*2,mask=n-1;
    Object[] k=new Object[n],t=new Object[n];boolean[] b=new boolean[n];int[] e=new int[n];
    float[] w=new float[n*6],oldV=vals;
    for(int i=0;i<oldCap;i++)if(epochs[i]==epoch){
    int j=mix(keys[i])&mask;while(e[j]==epoch)j=(j+1)&mask;
    k[j]=keys[i];e[j]=epoch;t[j]=targets[i];b[j]=flags[i];
    int sb=i*6,db=j*6;
    w[db]=oldV[sb];w[db+1]=oldV[sb+1];w[db+2]=oldV[sb+2];w[db+3]=oldV[sb+3];w[db+4]=oldV[sb+4];w[db+5]=oldV[sb+5];
    }
    keys=k;epochs=e;targets=t;flags=b;vals=w;
    }
    private void store(Object k,Object o){
    ensureTable();int i;
    if(optimize){
    boolean owned=busy&&!revoked&&busyKey==k&&busyOutput==o&&busySlot>=0;
    int h=owned?busyHash:mix(k);i=owned?busySlot:slot(k,h);
    if(epochs[i]!=epoch&&(count+1)*2>keys.length){grow();i=slot(k,h);
    if(owned)busySlot=i;else busySlot=-1;}
    if(!owned)busySlot=-1;
    }else{if((count+1)*2>keys.length)grow();i=slot(k);}
    if(epochs[i]!=epoch){count++;keys[i]=k;epochs[i]=epoch;}
    ops.store(o,targets,flags,vals,i);
    }
    private void dirty(Map m){if(vanillaDirty)return;vanillaDirty=true;if(keys==null)return;
    for(int i=0;i<keys.length;i++)if(epochs[i]==epoch&&!m.containsKey(keys[i])){Object o=create();read(i,o);m.put(keys[i],o);}}
    private boolean exactStock(Object d,Object k){return k!=null&&k.getClass()==ship&&d!=null&&d.getClass()==stockD;}
    public synchronized Object scratch(Object d,Object k,Map m){return scratchCore(d,k,m);}
    final Object scratchCore(Object d,Object k,Map m){
    if(busy||scratchInUse||vanillaDirty||!m.isEmpty()||!exactStock(d,k))return create();
    if(scratch==null)scratch=create();else ops.reset(scratch);
    scratchInUse=true;return scratch;
    }
    public synchronized void releaseScratch(Object o){releaseScratchCore(o);}
    final void releaseScratchCore(Object o){if(o==scratch){ops.clearTarget(scratch);scratchInUse=false;}}
    public synchronized Object detach(Object o){return detachCore(o);}
    final Object detachCore(Object o){if(o!=scratch)return o;Object fresh=create();copy(o,fresh);return fresh;}
    public synchronized int begin(Object d,Object k,Object out,Map m){return beginCore(d,k,out,m);}
    final int beginCore(Object d,Object k,Object out,Map m){
    if(!vanillaDirty&&m.isEmpty()&&exactStock(d,k)){
    if(skipLookup)return LEASE_SKIP_LOOKUP;
    ensureTable();
    int hash=mix(k),i=slot(k,hash);if(epochs[i]==epoch){read(i,out);return LEASE_HIT;}
    if(busy)return LEASE_FALLBACK;
    if(optimize){busyHash=hash;busySlot=i;}busyThread=Thread.currentThread();busyKey=k;busyOutput=out;revoked=false;busy=true;return LEASE_MISS;
    }
    dirty(m);if(m.containsKey(k)){copy(m.get(k),out);return LEASE_HIT;}
    fallback=new Fallback(out,k,fallback);return LEASE_FALLBACK;
    }
    public synchronized void end(int lease,Object out){endCore(lease,out);}
    final void endCore(int lease,Object out){
    if(lease==LEASE_MISS&&busy&&out==busyOutput&&Thread.currentThread()==busyThread){
    busy=false;busySlot=-1;busyThread=null;busyKey=busyOutput=null;revoked=false;
    }else if(lease==LEASE_FALLBACK&&fallback!=null){
    Fallback prev=null;for(Fallback f=fallback;f!=null;prev=f,f=f.next)if(f.out==out&&f.thread==Thread.currentThread()){
    if(prev==null)fallback=f.next;else prev.next=f.next;break;}
    }
    }
    public synchronized Object put(Map m,Object key,Object out){return putCore(m,key,out);}
    final Object putCore(Map m,Object key,Object out){
    if(skipLookup&&!vanillaDirty&&m.isEmpty())return null;
    if(busy&&out==busyOutput&&key==busyKey&&Thread.currentThread()==busyThread){
    if(revoked)return null;
    if(!vanillaDirty&&m.isEmpty()){store(key,out);return null;}
    dirty(m);return m.put(key,detachCore(out));
    }
    for(Fallback f=fallback;f!=null;f=f.next)if(f.out==out&&f.key==key&&f.thread==Thread.currentThread())return m.put(key,detachCore(out));
    return null;
    }
    public synchronized void clear(Map m){clearCore(m);}
    final void clearCore(Map m){m.clear();count=0;if(keys!=null){if(epoch==Integer.MAX_VALUE){
    Arrays.fill(epochs,0);Arrays.fill(keys,null);Arrays.fill(targets,null);epoch=1;
    }else epoch++;}busySlot=-1;vanillaDirty=false;fallback=null;if(busy)revoked=true;
    if(scratch!=null&&!scratchInUse)ops.clearTarget(scratch);}
}
