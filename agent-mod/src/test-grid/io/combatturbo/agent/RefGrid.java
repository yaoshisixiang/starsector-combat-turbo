package io.combatturbo.agent;
import java.util.*;
import com.fs.starfarer.api.combat.CollisionGridAPI;
import org.lwjgl.util.vector.Vector2f;

/** Test translation of RC8's float operations, list cells, linked-set collection and cursors.
 * A FastGridState backing exercises the kernel through exactly the same reference coordinates. */
final class RefGrid implements CollisionGridAPI {
    final int ox,oy,width,height;final float cell;
    final List<Object>[][] cells;final FastGridState fast;
    @SuppressWarnings("unchecked")
    RefGrid(float minX,float maxX,float minY,float maxY,float size,boolean useFast){
        cell=size;ox=-(int)Math.floor(minX/size);oy=-(int)Math.floor(minY/size);
        width=ox+(int)Math.ceil(maxX/size);height=oy+(int)Math.ceil(maxY/size);
        fast=useFast?new FastGridState(width,height):null;
        cells=useFast?null:(List<Object>[][])new List[width][height];
    }
    public void addObject(Object o,Vector2f v,float w,float h){change(o,v,w,h,true);}
    public void removeObject(Object o,Vector2f v,float w,float h){change(o,v,w,h,false);}
    void change(Object o,Vector2f v,float w,float h,boolean add){
        int sx=(int)(ox+(v.x-w/2)/cell),ex=(int)(ox+(v.x+w/2)/cell);
        int sy=(int)(oy+(v.y-h/2)/cell),ey=(int)(oy+(v.y+h/2)/cell);
        for(int x=sx;x<=ex;x++)for(int y=sy;y<=ey;y++){
            if(fast!=null){if(add)fast.addCell(x,y,o);else fast.removeCell(x,y,o);continue;}
            if(x<0||y<0||x>=width||y>=height)continue;
            var list=cells[x][y];
            if(add){if(list==null)cells[x][y]=list=new ArrayList<>();list.add(o);}
            else if(list!=null)list.remove(o);
        }
    }
    public Iterator<Object> getCheckIterator(Vector2f v,float w,float h){
        int sx=(int)(ox+(v.x-w/2)/cell),ex=(int)(ox+(v.x+w/2)/cell);
        int sy=(int)(oy+(v.y-h/2)/cell),ey=(int)(oy+(v.y+h/2)/cell);
        if(fast!=null)return fast.query(sx,ex,sy,ey);
        var result=new LinkedHashSet<Object>();
        for(int x=Math.max(0,sx);x<=Math.min(width-1,ex);x++)
            for(int y=Math.max(0,sy);y<=Math.min(height-1,ey);y++)
                if(cells[x][y]!=null)result.addAll(cells[x][y]);
        return new Snapshot(result);
    }
    static final class Snapshot implements Iterator<Object>{
        final Set<Object> values;final Iterator<Object> it;
        Snapshot(Set<Object> values){this.values=values;it=values.iterator();}
        Snapshot rewind(){return new Snapshot(values);}
        public boolean hasNext(){return it.hasNext();}public Object next(){return it.next();}
    }
}