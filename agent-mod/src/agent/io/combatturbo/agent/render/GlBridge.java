package io.combatturbo.agent.render;

import java.lang.invoke.*;
import java.nio.*;
import java.net.URL;
import java.util.*;

/** LWJGL 2.9.x fixed function bridge. All descriptors at this boundary are JDK types.
 * Native functions are resolved once; no reflective varargs/boxing in upload/vertex paths.
 * The CPU affine transform is valid only on an isolated modelview, unlit, no TexGen pass.
 */
final class GlBridge implements RenderBatch.Driver {
    private static final Class<?> I=int.class, V=void.class, L=long.class, F=float.class, B=byte.class;
    static final int ARRAY=34962,TEX=3553,BLEND=3042,T0=33984;
    static final int VBO_CAPACITY=4*1024*1024-(4*1024*1024)%RenderBatch.STRIDE;
    private static Class<?> api(String n)throws ClassNotFoundException{
        return Class.forName("org.lwjgl.opengl."+n,false,GlBridge.class.getClassLoader());
    }
    interface Classes { Class<?> get(String name)throws ClassNotFoundException; }
    private final Classes classes;private final java.util.function.BooleanSupplier world;
    GlBridge(){this(GlBridge::api,WorldStack::vanilla);}
    GlBridge(Classes classes,java.util.function.BooleanSupplier world){this.classes=classes;this.world=world;}
    private MethodHandle fn(String c,String n,Class<?> r,Class<?>...p)throws ReflectiveOperationException{
        return MethodHandles.publicLookup().findStatic(classes.get(c),n,MethodType.methodType(r,p));
    }
    private final class API {
        final MethodHandle current,created,get,gets,on,enable,disable,bindTex,wrap,blend,color,uv,
          gen,bind,data,sub,vertex,coord,col,enableArr,draw,push,pop,serverUnit,clientUnit,
          genVao,bindVao,genArbVao,bindArbVao,arbProgram,attrib;
        API()throws ReflectiveOperationException{
            current=fn("GLContext","getCapabilities",classes.get("ContextCapabilities")).asType(MethodType.methodType(Object.class));
            created=fn("Display","isCreated",boolean.class);get=fn("GL11","glGetInteger",I,I);
            gets=fn("GL11","glGetInteger",V,I,IntBuffer.class);on=fn("GL11","glIsEnabled",boolean.class,I);
            enable=fn("GL11","glEnable",V,I);disable=fn("GL11","glDisable",V,I);
            bindTex=fn("GL11","glBindTexture",V,I,I);wrap=fn("GL11","glTexParameteri",V,I,I,I);
            blend=fn("GL11","glBlendFunc",V,I,I);color=fn("GL11","glColor4ub",V,B,B,B,B);uv=fn("GL11","glTexCoord2f",V,F,F);
            gen=fn("GL15","glGenBuffers",I);bind=fn("GL15","glBindBuffer",V,I,I);
            data=fn("GL15","glBufferData",V,I,L,I);sub=fn("GL15","glBufferSubData",V,I,L,ByteBuffer.class);
            vertex=fn("GL11","glVertexPointer",V,I,I,I,L);coord=fn("GL11","glTexCoordPointer",V,I,I,I,L);col=fn("GL11","glColorPointer",V,I,I,I,L);
            enableArr=fn("GL11","glEnableClientState",V,I);draw=fn("GL11","glDrawArrays",V,I,I,I);
            push=fn("GL11","glPushClientAttrib",V,I);pop=fn("GL11","glPopClientAttrib",V);
            serverUnit=fn("GL13","glActiveTexture",V,I);clientUnit=fn("GL13","glClientActiveTexture",V,I);
            genVao=fn("GL30","glGenVertexArrays",I);bindVao=fn("GL30","glBindVertexArray",V,I);
            genArbVao=fn("ARBVertexArrayObject","glGenVertexArrays",I);bindArbVao=fn("ARBVertexArrayObject","glBindVertexArray",V,I);
            arbProgram=fn("ARBShaderObjects","glGetHandleARB",I,I);
            attrib=fn("GL20","glGetVertexAttrib",V,I,I,IntBuffer.class);
        }
    }
    private API a; private boolean noAPI;
    final IntBuffer ints=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asIntBuffer();
    // Weak caps keys: native names are associated with their context only. If the display is destroyed,
    // GL releases its objects; switching back to another still-live context reuses that context's names.
    private final WeakHashMap<Object,Caps> cache=new WeakHashMap<>();
    private Caps c;
    private static final class Caps{
        boolean vao,arbVao,fbo,separateFbo,gl20,arbShaders,pipe,vertexProg,fragmentProg,rect;
        int vbo,privateVao,units,attribs,priorArray,priorVao,maxModelView,maxClientAttrib,writeOffset;
        boolean streamingReady;
        String denied;
    }
    void verifyBindings()throws ReflectiveOperationException{if(a==null)a=new API();}
    public Object context()throws Throwable{
        if(noAPI)return null;
        if(a==null)try{a=new API();}catch(ReflectiveOperationException|LinkageError bad){noAPI=true;RenderBatch.reason("LWJGL 2 binding unavailable: "+bad.getClass().getSimpleName());return null;}
        if(!(boolean)a.created.invokeExact())return null;
        try{return (Object)a.current.invokeExact();}catch(IllegalStateException absent){return null;}
    }
    private boolean has(Object caps,String n)throws ReflectiveOperationException{return caps.getClass().getField(n).getBoolean(caps);}
    private int q(int name)throws Throwable{return (int)a.get.invokeExact(name);}
    private boolean on(int name)throws Throwable{return (boolean)a.on.invokeExact(name);}
    private void wrap(int value)throws Throwable{a.wrap.invokeExact(TEX,10242,value);a.wrap.invokeExact(TEX,10243,value);}
    private Caps probe(Object token)throws Throwable{
        Caps p=new Caps();
        if(!has(token,"OpenGL15")||!has(token,"OpenGL11")){p.denied="no GL15 compatibility functions";return p;}
        boolean g30=has(token,"OpenGL30"), g31=has(token,"OpenGL31"),g32=has(token,"OpenGL32");
        if((g32&&(q(0x9126)&2)==0)||(!g32&&g31&&!has(token,"GL_ARB_compatibility"))||(g30&&(q(0x821e)&1)!=0)){
            p.denied="not a compatibility context";return p;
        }
        p.vao=g30;p.arbVao=!g30&&has(token,"GL_ARB_vertex_array_object");p.gl20=has(token,"OpenGL20");
        p.arbShaders=!p.gl20&&has(token,"GL_ARB_shader_objects");
        p.separateFbo=g30||has(token,"GL_ARB_framebuffer_object");p.fbo=p.separateFbo||has(token,"GL_EXT_framebuffer_object");
        p.pipe=has(token,"OpenGL41")||has(token,"GL_ARB_separate_shader_objects");
        p.vertexProg=has(token,"GL_ARB_vertex_program");p.fragmentProg=has(token,"GL_ARB_fragment_program");
        p.rect=has(token,"GL_ARB_texture_rectangle")||has(token,"GL_EXT_texture_rectangle");
        p.units=Math.max(1,q(0x84e2));p.attribs=p.gl20?q(0x8869):0;
        p.maxModelView=q(0x0d36);
        if(!p.vao&&!p.arbVao)p.maxClientAttrib=q(0x0d3b);
        // On a 1.5 implementation with generic arrays but no VAO or GL20 queries, leave them untouched.
        if(!p.vao&&!p.arbVao&&!p.gl20&&p.vertexProg)p.denied="legacy generic array state is opaque";
        return p;
    }
    public boolean worldPass(){return world.getAsBoolean();}
    public String admit(Object token)throws Throwable{
        c=cache.get(token);if(c==null){c=probe(token);cache.put(token,c);}if(c.denied!=null)return c.denied;
        if(q(0x0ba0)!=0x1700 || q(0x0c40)!=0x1c00 || q(0x0b33)!=0)return "matrix/render/list mode";
        if(q(0x0ba3)>=c.maxModelView)return "modelview stack exhausted";
        if(q(0x84e0)!=T0||q(0x84e1)!=T0)return "non-default active texture";
        if((c.gl20&&q(0x8b8d)!=0)||(c.arbShaders&&(int)a.arbProgram.invokeExact(0x8b40)!=0)||(c.pipe&&q(0x825a)!=0))return "shader or program pipeline";
        if(c.fbo&&(q(0x8ca6)!=0||(c.separateFbo&&q(0x8caa)!=0)))return "offscreen framebuffer";
        if((c.vertexProg&&on(0x8620))||(c.fragmentProg&&on(0x8804)))return "assembly program";
        if(on(0x0b50)||on(0x0b57)||on(0x0c60)||on(0x0c61)||on(0x0c62)||on(0x0c63))return "lighting, color material or generated coordinates";
        if(on(0x0de0)||on(0x806f)||on(0x8513)||(c.rect&&on(0x84f5)))return "non-2D texture";
        a.gets.invokeExact(0x0b40,ints);
        if(ints.get(0)!=0x1b02||ints.get(1)!=0x1b02||q(0x0b54)!=0x1d01)return "non-smooth or non-fill";
        boolean legacy=!c.vao&&!c.arbVao;
        if(legacy){
            if(q(0xbb1)>=c.maxClientAttrib)return "client stack exhausted";
            if(on(0x8075)||on(0x8077)||on(0x8079)||on(0x8457)||on(0x845e))return "foreign legacy client array";
            for(int i=0;i<c.attribs;i++){a.attrib.invokeExact(i,0x8622,ints);if(ints.get(0)!=0)return "foreign generic attribute";}
        }
        try{for(int u=1;u<c.units;u++){
            a.serverUnit.invokeExact(T0+u);
            if(on(TEX)||on(0x0de0)||on(0x806f)||on(0x8513)||(c.rect&&on(0x84f5)))return "multitexture pass";
            if(legacy){a.clientUnit.invokeExact(T0+u);if(on(0x8078))return "foreign multitexture client array";}
        }}finally{a.serverUnit.invokeExact(T0);if(legacy)a.clientUnit.invokeExact(T0);}
        // Structured render ownership invalidates admission before untracked GL state changes.
        c.priorArray=q(0x8894);c.priorVao=legacy?0:q(0x85b5);
        if(c.vbo==0)c.vbo=(int)a.gen.invokeExact();
        if(!legacy&&c.privateVao==0)c.privateVao=(int)(c.vao?a.genVao:a.genArbVao).invokeExact();
        if(c.vbo==0||(!legacy&&c.privateVao==0))return "cannot allocate streaming object";
        if(!c.streamingReady){
            final MethodHandle bindVao=c.vao?a.bindVao:a.bindArbVao;
            try{
                a.bind.invokeExact(ARRAY,c.vbo);
                a.data.invokeExact(ARRAY,(long)VBO_CAPACITY,35040);
                if(!legacy){bindVao.invokeExact(c.privateVao);setupArrays();}
                c.streamingReady=true;
            }finally{
                if(!legacy)bindVao.invokeExact(c.priorVao);
                a.bind.invokeExact(ARRAY,c.priorArray);
            }
        }
        return null;
    }
    private void setupArrays()throws Throwable{
        a.vertex.invokeExact(2,5126,20,0L);a.coord.invokeExact(2,5126,20,8L);a.col.invokeExact(4,5121,20,16L);
        a.enableArr.invokeExact(0x8074);a.enableArr.invokeExact(0x8078);a.enableArr.invokeExact(0x8076);
    }
    public void draw(RenderBatch.State s,ByteBuffer bytes)throws Throwable{
        final int used=bytes.remaining();
        if(used==0)return;
        if(used>VBO_CAPACITY||used%(4*RenderBatch.STRIDE)!=0)throw new IllegalArgumentException("invalid quad upload range");
        final int n=used/RenderBatch.STRIDE;
        final boolean sprite=s.kind==1,vao=c.vao||c.arbVao;
        final MethodHandle bindVao=c.vao?a.bindVao:a.bindArbVao;
        if(sprite){
            a.bindTex.invokeExact(TEX,s.texture);if(s.clamp)wrap(33071);
            a.enable.invokeExact(TEX);a.enable.invokeExact(BLEND);
        }
        // Particle preBatch already established the first texture and both enables.
        if(sprite||s.kind==3){
            a.blend.invokeExact(s.src,s.dst);
        }
        if(!vao)a.push.invokeExact(2);
        try{
            a.bind.invokeExact(ARRAY,c.vbo);
            if(used>VBO_CAPACITY-c.writeOffset){
                a.data.invokeExact(ARRAY,(long)VBO_CAPACITY,35040);
                c.writeOffset=0;
                RenderBatch.noteOrphan();
            }
            final int offset=c.writeOffset;
            a.sub.invokeExact(ARRAY,(long)offset,bytes);
            c.writeOffset=offset+used;
            if(vao)bindVao.invokeExact(c.privateVao);else setupArrays();
            a.draw.invokeExact(7,offset/RenderBatch.STRIDE,n);
        }finally{
            if(vao)bindVao.invokeExact(c.priorVao);else a.pop.invokeExact();
            a.bind.invokeExact(ARRAY,c.priorArray);
            if(sprite){a.disable.invokeExact(BLEND);if(s.clamp)wrap(10497);}
            int p=s.lastColor;a.color.invokeExact((byte)(p>>>24),(byte)(p>>>16),(byte)(p>>>8),(byte)p);a.uv.invokeExact(s.lastU,s.lastV);
        }
    }

    // Cold outer-pass provenance, never used by GL admission/flush. Mod callbacks cannot admit a vanilla
    // leaf by recursively invoking a renderer with vanilla arguments, including new/unknown plugins.
    private static final class WorldStack{
        static final StackWalker WALK=StackWalker.getInstance(StackWalker.Option.RETAIN_CLASS_REFERENCE);
        static URL anchor(String name){
            try{return Class.forName(name,false,GlBridge.class.getClassLoader()).getProtectionDomain().getCodeSource().getLocation();}
            catch(Exception|LinkageError no){return null;}
        }
        static final URL GAME=anchor("com.fs.starfarer.combat.CombatEngine"),COMMON=anchor("com.fs.graphics.Sprite");
        static final ClassValue<Boolean> TRUST=new ClassValue<>(){protected Boolean computeValue(Class<?> k){
            if(k.getClassLoader()!=GlBridge.class.getClassLoader()||!k.getName().startsWith("com.fs."))return false;
            var cs=k.getProtectionDomain().getCodeSource();if(cs==null)return false;
            String url=cs.getLocation().toExternalForm();
            return GAME!=null&&url.equals(GAME.toExternalForm())||COMMON!=null&&url.equals(COMMON.toExternalForm());
        }};
        static boolean vanilla(){return WALK.walk(st->{
            var it=st.iterator();boolean engine=false;
            while(it.hasNext()){var f=it.next();var k=f.getDeclaringClass();var n=k.getName();
                if(n.startsWith("io.combatturbo.agent.render.")&&k.getClassLoader()==GlBridge.class.getClassLoader())continue;
                if(!TRUST.get(k))return false;
                if(n.equals("com.fs.starfarer.combat.CombatEngine")&&f.getMethodName().equals("render"))engine=true;
                if(n.equals("com.fs.starfarer.combat.CombatState")&&f.getMethodName().equals("traverse"))return engine;
            }return false;
        });}
    }
}