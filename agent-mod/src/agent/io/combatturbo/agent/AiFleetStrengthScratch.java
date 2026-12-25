package io.combatturbo.agent;
import java.util.*;
/** Owner-thread storage for the two independent stock strength accumulator sets. */
public final class AiFleetStrengthScratch {
    private AiFleetStrengthScratch(){}
    private static final ThreadLocal<Frame> LOCAL=ThreadLocal.withInitial(()->new Frame(false));
    public static final class Frame{
        public final Set<Object> wings,deployed;
        private final boolean fallback;
        private boolean busy;
        private Frame(boolean nested){fallback=nested;wings=nested?new HashSet<>():new StampSet();deployed=nested?new HashSet<>():new StampSet();}
    }
    public static Frame acquire(){Frame f=LOCAL.get();if(f.busy)return new Frame(true);f.busy=true;return f;}
    public static void release(Frame f){if(!f.fallback){((StampSet)f.wings).clear();((StampSet)f.deployed).clear();f.busy=false;}}
    // Custom wing/member subclasses may override equality. Migrate to an ordinary
    // HashSet before invoking their first hashCode/equals, even on a contains miss.
    private static final ClassValue<Boolean> IDENTITY=new ClassValue<>(){
        protected Boolean computeValue(Class<?> c){try{return c.getMethod("equals",Object.class).getDeclaringClass()==Object.class
            &&c.getMethod("hashCode").getDeclaringClass()==Object.class;}catch(ReflectiveOperationException|SecurityException|LinkageError e){return false;}}
    };
    static final class StampSet extends AbstractSet<Object>{
        Object[] keys=new Object[16];int[] stamps=new int[16],touched=new int[8];int epoch=1,n;
        HashSet<Object> ordinary;
        private void migrate(){var s=new HashSet<Object>();for(int j=0;j<n;j++)s.add(keys[touched[j]]);ordinary=s;}
        private boolean foreign(Object x){if(ordinary!=null)return true;if(x!=null&&!IDENTITY.get(x.getClass())){migrate();return true;}return false;}
        int slot(Object x){int h=System.identityHashCode(x);int i=(h^(h>>>16))&(keys.length-1);
            while(stamps[i]==epoch&&keys[i]!=x)i=(i+1)&(keys.length-1);return i;}
        private void grow(){Object[] old=keys;int[] order=touched;
            int cap=Math.multiplyExact(keys.length,2);Object[] k=new Object[cap];int[] st=new int[cap],t=new int[cap/2];
            keys=k;stamps=st;touched=t;for(int j=0;j<n;j++){Object x=old[order[j]];int i=slot(x);keys[i]=x;stamps[i]=epoch;touched[j]=i;}}
        public boolean contains(Object x){return foreign(x)?ordinary.contains(x):stamps[slot(x)]==epoch;}
        public boolean add(Object x){if(foreign(x))return ordinary.add(x);int i=slot(x);if(stamps[i]==epoch)return false;
            if(n==touched.length){grow();i=slot(x);}keys[i]=x;stamps[i]=epoch;touched[n++]=i;return true;}
        public int size(){return ordinary==null?n:ordinary.size();}
        public Iterator<Object> iterator(){throw new UnsupportedOperationException();}
        public void clear(){for(int j=0;j<n;j++)keys[touched[j]]=null;n=0;ordinary=null;if(++epoch<=0){Arrays.fill(stamps,0);Arrays.fill(keys,null);epoch=1;}}
    }
}
