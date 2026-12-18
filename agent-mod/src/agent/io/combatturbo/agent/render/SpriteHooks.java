package io.combatturbo.agent.render;

import java.awt.Color;
import java.lang.invoke.*;

/** Narrow Sprite bridge; vanilla remains the fallback before any vertex is reserved. */
public final class SpriteHooks {
    private static final class Scope {Object permit; int depth; boolean opaque;}
    private static final ThreadLocal<Scope> scopes=ThreadLocal.withInitial(Scope::new);
    public static void enterScope() {
        LegacyScopes.enterScope();
        scopes.get().depth++;
    }
    public static void exitScope() {
        Scope s=scopes.get();
        try {clear();LegacyScopes.exitScope();} finally {s.depth--;}
    }
    // Jitter/offset loops can be reached through the broad layered dispatcher. Reuse the strict
    // caller gate and one fresh baseline per entire loop; do not admit unknown layered renderers.
    public static void enterWorldScope(){enterScope();}
    public static void exitWorldScope(){exitScope();}
    private static void opaque(Scope s) {
        if(!s.opaque){RenderBatch.barrierBeforeOpaque();s.opaque=true;}
    }
    private record Texture(MethodHandle id, MethodHandle target) {}
    private static final Texture INVALID = new Texture(null,null);
    private static final ClassValue<Texture> textures = new ClassValue<>() {
        @Override protected Texture computeValue(Class<?> c) {
            try {
                if (!c.getName().equals("com.fs.graphics.Object")) return INVALID;
                var lookup=MethodHandles.privateLookupIn(c, MethodHandles.lookup());
                var type=MethodType.methodType(int.class,Object.class);
                return new Texture(lookup.findGetter(c,"\u00f400000",int.class).asType(type),
                                   lookup.findGetter(c,"\u00f600000",int.class).asType(type));
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {return INVALID;}
        }
    };
    static int textureId(Object texture) {
        if(texture==null)return 0;
        Texture t=textures.get(texture.getClass());
        try {
            return t!=INVALID && (int)t.target.invokeExact(texture)==3553 ? (int)t.id.invokeExact(texture) : 0;
        }catch(Throwable e){
            if(e instanceof Error fatal)throw fatal;
            return 0;
        }
    }
    public static void guardedReceiver(Object receiver,Class<?> expected,boolean draw) {
        if (!RenderBatch.active()) return;
        Scope s=scopes.get();
        if(s.depth!=1)return;
        if (receiver == null || receiver.getClass() != expected) {opaque(s);return;}
        if (draw) s.permit=receiver;
    }
    public static void clear() {
        Scope s=scopes.get();
        if(s.depth!=1)return;
        s.permit=null;
        if(s.opaque){s.opaque=false;RenderBatch.barrierAfterOpaque();}
    }
    // Both methods must consume the arm before calling into game-extensible code.
    public static boolean render(Object self,Object texture,Color color,float alpha,int src,int dst,boolean clamp,
        float x,float y,int offX,int offY,float w,float h,float cx,float cy,float angle,
        float tx,float ty,float tw,float th) {
        return submit(self,texture,color,alpha,src,dst,clamp,true,false,x,y,offX,offY,w,h,cx,cy,angle,
            tx,ty,tw,th,0,0,1,1);
    }
    public static boolean region(Object self,Object texture,Color color,float alpha,int src,int dst,boolean bind,
        float x,float y,int offX,int offY,float w,float h,float cx,float cy,float angle,
        float tw,float th,float rx,float ry,float rw,float rh) {
        return submit(self,texture,color,alpha,src,dst,false,bind,true,x,y,offX,offY,w,h,cx,cy,angle,
            0,0,tw,th,rx,ry,rw,rh);
    }
    private static boolean submit(Object self,Object texture,Color color,float alpha,int src,int dst,
        boolean clamp,boolean bind,boolean region,float x,float y,int offX,int offY,float w,float h,
        float cx,float cy,float angle,float tx,float ty,float tw,float th,float rx,float ry,float rw,float rh) {
        if (!RenderBatch.active()) return false;
        Scope scope=scopes.get(); Object armed=scope.permit; scope.permit=null;
        if (scope.depth!=1 || armed!=self || !bind) {RenderBatch.flush();return false;}
        if (texture==null) return true;
        if(color==null || color.getClass()!=Color.class){opaque(scope);return false;} // original null-texture early return has no state changes
        Texture t=textures.get(texture.getClass());
        int id;
        try {
            if(t==INVALID || (int)t.target.invokeExact(texture)!=3553) {opaque(scope);return false;}
            id=(int)t.id.invokeExact(texture);
        } catch (Throwable e) {RenderBatch.flush();return false;}
        // Invalid texture names and legacy non-game blend factors stay on their native path.
        if(id<=0 || src!=770 || (dst!=771 && dst!=1) ||
           !Float.isFinite(x+y+w+h+angle+cx+cy+tx+ty+tw+th+rx+ry+rw+rh)) {
            RenderBatch.flush();return false;
        }
        if(!RenderBatch.sprite(id,src,dst,clamp)){RenderBatch.flush();return false;}
        int rgba=color.getRGB()<<8 | ((byte)(int)(color.getAlpha()*alpha)&255);
        quad(x,y,offX,offY,w,h,cx,cy,angle,tx,ty,tw,th,region,rx,ry,rw,rh,rgba);
        return true;
    }
    static void quad(float x,float y,int offX,int offY,float w,float h,float cx,float cy,float angle,
        float tx,float ty,float tw,float th,boolean region,float rx,float ry,float rw,float rh,int rgba) {
        float hx=w/2,hy=h/2;
        if(cx==-1 || cy==-1){cx=hx;cy=hy;}
        float px=(x+offX)+hx,py=(y+offY)+hy;
        double r=Math.toRadians(angle);
        float c=(float)Math.cos(r),s=(float)Math.sin(r);
        float l=region?rx*w:0, b=region?ry*h:0, rt=region?(rx+rw)*w:w, top=region?(ry+rh)*h:h;
        float u0=region?rx*tw+.001f:tx+0f, v0=region?ry*th+.001f:ty+0f;
        float u1=region?(rx+rw)*tw-.001f:(tx+tw)-0f;
        float v1=region?(ry+rh)*th-.001f:(ty+th)-0f;
        vertex(l-cx,b-cy,px,py,c,s,u0,v0,rgba);
        vertex(l-cx,top-cy,px,py,c,s,u0,v1,rgba);
        vertex(rt-cx,top-cy,px,py,c,s,u1,v1,rgba);
        vertex(rt-cx,b-cy,px,py,c,s,u1,v0,rgba);
        RenderBatch.post(u1,v0,rgba);
    }
    private static void vertex(float x,float y,float px,float py,float c,float s,float u,float v,int rgba) {
        RenderBatch.vertex(px+(c*x-s*y),py+(s*x+c*y),u,v,rgba);
    }
}
