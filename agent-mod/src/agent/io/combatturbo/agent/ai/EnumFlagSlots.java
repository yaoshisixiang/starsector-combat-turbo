package io.combatturbo.agent.ai;
import java.util.*;
/** Private flags Map remains a live, write-through view of the indexed storage. All game API entry points hold the original guard monitor. */
public final class EnumFlagSlots extends AbstractMap<Object,Object> {
    public final Object[] slots;
    private final Object[] keys;
    private final boolean[] present;
    public Object nullData;
    private boolean hasNull;
    public int activeCount;
    public EnumFlagSlots(Object[] keys,Object[] slots){this.keys=keys;this.slots=slots;present=new boolean[keys.length];}
    private int index(Object k){if(k==null)return keys.length;if(!(k instanceof Enum<?> e))return -1;int i=e.ordinal();return i<keys.length&&keys[i]==k?i:-1;}
    public boolean containsKey(Object key){int i=index(key);return i>=0&&(i==keys.length?hasNull:present[i]);}
    public boolean isPresent(int i){return i>=0&&i<keys.length&&present[i];}
    public boolean hasNull(){return hasNull;}
    public Object at(int i){return i==keys.length?nullData:slots[i];}
    public Object advancing(int i){
        Object data=at(i);
        if(data==null&&(i==keys.length?hasNull:present[i]))throw new NullPointerException("explicit null FlagData");
        return data;
    }
    public int size(){return activeCount;}
    public Object get(Object key){int i=index(key);return i<0?null:at(i);}
    public Object put(Object key,Object value){int i=index(key);if(i<0)throw new ClassCastException("not AIFlags");Object old=at(i);if(i==keys.length){if(!hasNull)activeCount++;hasNull=true;nullData=value;}else{slots[i]=value;if(!present[i])activeCount++;present[i]=true;}return old;}
    public Object drop(int i){Object old=at(i);if(i==keys.length){if(hasNull)activeCount--;hasNull=false;nullData=null;}else{if(present[i])activeCount--;present[i]=false;slots[i]=null;}return old;}
    public Object remove(Object k){int i=index(k);return i<0?null:drop(i);}
    public Set<Entry<Object,Object>> entrySet(){return new AbstractSet<>(){
    public int size(){return activeCount;}
        public Iterator<Entry<Object,Object>> iterator(){return new Iterator<>(){int i=0,last=-1;public boolean hasNext(){while(i<keys.length&&!present[i])i++;return i<keys.length||i==keys.length&&hasNull;}
            public Entry<Object,Object> next(){if(!hasNext())throw new NoSuchElementException();int n=i++;last=n;Object k=n==keys.length?null:keys[n];return new SimpleEntry<>(k,at(n)){public Object setValue(Object v){Object old=put(k,v);super.setValue(v);return old;}};}
            public void remove(){if(last<0)throw new IllegalStateException();drop(last);last=-1;}};}};}
}
