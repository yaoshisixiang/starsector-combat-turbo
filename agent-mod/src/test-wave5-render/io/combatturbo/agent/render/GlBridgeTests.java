package io.combatturbo.agent.render;

import java.nio.*;
import java.util.*;

/** Runs the *production* MethodHandle upload/probe/restore implementation with a stateful GL2 stand-in.
 * No game class, GL native context, window or GPU is created. */
public final class GlBridgeTests {
    static void need(boolean b,String s){if(!b)throw new AssertionError(s);}
    public static final class Caps{
        public boolean OpenGL11=true,OpenGL15=true,OpenGL20=true,OpenGL30=true,OpenGL31=true,OpenGL32=true,OpenGL41=true,
            GL_ARB_compatibility=true,GL_ARB_shader_objects=true,GL_ARB_framebuffer_object=true,GL_ARB_vertex_array_object=false,
            GL_ARB_separate_shader_objects=true,GL_ARB_vertex_program=true,GL_ARB_fragment_program=true,GL_EXT_framebuffer_object=true,
            GL_ARB_texture_rectangle=true,GL_EXT_texture_rectangle=true;
    }
    public static final class Fake {
        static Caps caps;static boolean display;
        static int active,client,vao,array,tex,src,dst,program,fbo,read,mode,shade,stack,name,currentColor,wrapS,wrapT;
        static float cu,cv;static int bytes,orphan,stride,ptr,enabled,offset,end,query,limits,draws;static boolean blend,textured;
        static long crc;static List<String> trace=new ArrayList<>();
        static Map<Integer,Integer> pointers=new HashMap<>();static int savedPtrs,savedBuffer;
        static void reset(){
            caps=new Caps();display=true;active=client=33984;vao=5;array=33;tex=32;
            src=3;dst=4;program=fbo=read=0;mode=0x1700;shade=0x1d01;stack=0;name=500;
            currentColor=0x42;wrapS=wrapT=10497;cu=cv=-1;bytes=orphan=stride=ptr=enabled=offset=end=query=limits=draws=0;blend=false;textured=true;
            pointers.clear();pointers.put(vao,0x36);trace.clear();
        }
        public static Caps getCapabilities(){return caps;}public static boolean isCreated(){return display;}
        public static int glGetInteger(int k){query++;if(k==0xd36||k==0xd3b)limits++;return switch(k){
            case 0x9126->2;case 0x821e->0;case 0x84e2->2;case 0x8869->4;
            case 0xba0->mode;case 0x0c40->0x1c00;case 0xb33->0;case 0xba3->2;case 0xd36->32;
            case 0x84e0->active;case 0x84e1->client;case 0x8b8d->program;case 0x825a->0;
            case 0x8ca6->fbo;case 0x8caa->read;case 0xb54->shade;case 0xbb1->stack;case 0xd3b->16;
            case 0x8894->array;case 0x85b5->vao;default->throw new AssertionError("unmodeled query "+k);};}
        public static void glGetInteger(int k,IntBuffer b){need(k==0xb40,"mode");b.put(0,0x1b02).put(1,0x1b02);}
        public static boolean glIsEnabled(int k){return k==3553&&active==33984&&textured;}
        public static void glActiveTexture(int i){active=i;} public static void glClientActiveTexture(int i){client=i;}
        public static void glEnable(int k){if(k==3553)textured=true;else if(k==3042)blend=true;else throw new AssertionError();}
        public static void glDisable(int k){need(k==3042,"disable");blend=false;}
        public static void glBindTexture(int t,int v){need(t==3553,"target");tex=v;}
        public static void glTexParameteri(int t,int k,int v){need(t==3553,"wrap target");if(k==10242)wrapS=v;else if(k==10243)wrapT=v;else throw new AssertionError();}
        public static void glBlendFunc(int s,int d){src=s;dst=d;}
        public static void glColor4ub(byte r,byte g,byte b,byte a){currentColor=((r&255)<<24)|((g&255)<<16)|((b&255)<<8)|(a&255);}
        public static void glTexCoord2f(float u,float v){cu=u;cv=v;}
        public static int glGenBuffers(){return ++name;} public static int glGenVertexArrays(){return ++name;}
        public static void glBindVertexArray(int v){vao=v;}public static void glBindBuffer(int target,int id){need(target==34962,"array");array=id;}
        public static void glBufferData(int t,long n,int usage){need(t==34962&&array>500&&usage==35040&&n==GlBridge.VBO_CAPACITY,"orphan allocation");orphan++;bytes=end=0;}
        public static void glBufferSubData(int t,long off,ByteBuffer b){
            need(t==34962&&off==end&&off+b.remaining()<=GlBridge.VBO_CAPACITY&&b.isDirect()&&b.order()==ByteOrder.nativeOrder(),"subdata");
            bytes=b.remaining();offset=(int)off;end=offset+bytes;crc=0;for(int j=0;j<bytes;j++)crc=(crc*31+(b.get(b.position()+j)&255))&0xffff_ffffL;
        }
        static void pointer(int key,int n,int type,int s,long off){
            int reqN=key==4?4:2,reqT=key==4?5121:5126;long reqOff=key==1?0:key==2?8:16;
            need(n==reqN&&type==reqT&&s==20&&off==reqOff&&array>500,"VBO pointer type/offset");
            ptr++;pointers.merge(vao,key,(a,b)->a|b);
        }
        public static void glVertexPointer(int n,int t,int s,long off){pointer(1,n,t,s,off);}
        public static void glTexCoordPointer(int n,int t,int s,long off){pointer(2,n,t,s,off);}
        public static void glColorPointer(int n,int t,int s,long off){pointer(4,n,t,s,off);}
        public static void glEnableClientState(int k){enabled++;need(k==0x8074||k==0x8078||k==0x8076,"array enable");}
        public static void glDrawArrays(int mode,int off,int n){
            need(mode==7&&off*20==offset&&n*20==bytes&&(pointers.get(vao)&7)==7,"draw range");
            draws++;trace.add(n+":"+tex+":"+src+":"+dst+":"+wrapS+":"+wrapT+":"+blend);
        }
        public static void glPushClientAttrib(int mask){need(mask==2&&stack++==0,"push");savedPtrs=pointers.getOrDefault(vao,0);savedBuffer=array;}
        public static void glPopClientAttrib(){need(stack--==1,"pop");pointers.put(vao,savedPtrs);array=savedBuffer;}
        public static int glGetHandleARB(int k){return program;}
        public static void glGetVertexAttrib(int k,int p,IntBuffer b){b.put(0,0);}
    }
    static void begin(){ RenderBatch.enterScope();need(RenderBatch.active(),"admission"); }
    static void submit(int tex,int d,boolean clamp,int color){
        need(RenderBatch.sprite(tex,770,d,clamp),"sprite admission");
        for(int j=0;j<4;j++)RenderBatch.vertex(j+0.5f,-j,j*.25f,1-j*.25f,color);
        RenderBatch.post(.75f,.25f,color);
    }
    static void setup(){Fake.reset();RenderBatch.testDriver(new GlBridge(n->n.equals("ContextCapabilities")?Caps.class:Fake.class,()->true));RenderBatch.enterPass();}
    static void invalidate(){RenderBatch.barrierBeforeOpaque();RenderBatch.barrierAfterOpaque();}
    static void restore(){need(Fake.vao==5&&Fake.array==33&&Fake.pointers.get(5)==0x36&&Fake.active==33984&&Fake.client==33984&&Fake.stack==0,"foreign VAO/array/units");}
    static void ring(boolean legacy,boolean arb)throws Throwable{
        Fake.reset();
        if(legacy||arb)Fake.caps.OpenGL30=Fake.caps.OpenGL31=Fake.caps.OpenGL32=false;
        Fake.caps.GL_ARB_vertex_array_object=arb;
        if(legacy)Fake.vao=0;
        GlBridge b=new GlBridge(n->n.equals("ContextCapabilities")?Caps.class:Fake.class,()->true);
        need(b.admit(b.context())==null,"ring admit");
        int limits=Fake.limits;
        need(b.admit(b.context())==null&&Fake.limits==limits,"static stack limit cache");
        ByteBuffer payload=ByteBuffer.allocateDirect(RenderBatch.BYTES+20).order(ByteOrder.nativeOrder());
        RenderBatch.State state=new RenderBatch.State(b);
        int queries=Fake.query;
        for(int i=0;i<14;i++){
            payload.position(20).limit(20+RenderBatch.BYTES);
            b.draw(state,payload);
            need(Fake.offset==i%12*RenderBatch.BYTES,"append/wrap offset "+i);
            need(Fake.orphan==(i<12?1:2),"single wrap");
            need(Fake.ptr==(legacy?(i+1)*3:3)&&Fake.enabled==Fake.ptr,"VAO array setup count");
            need(Fake.stack==0&&Fake.array==33&&Fake.vao==(legacy?0:5),"ring restores bindings");
        }
        need(Fake.query==queries&&Fake.draws==14,"no binding or static queries in flush");
        if(!legacy){
            Fake.vao=51;Fake.array=53;
            need(b.admit(b.context())==null&&Fake.limits==limits,"re-admit preserves cached static caps");
            Fake.tex=71;Fake.blend=true;Fake.textured=true;state.kind=3;state.src=5;state.dst=6;
            b.draw(state,payload);
            need(Fake.vao==51&&Fake.array==53&&Fake.orphan==2&&Fake.ptr==3&&Fake.offset==2*RenderBatch.BYTES,"continued ring and new foreign bindings");
            need(Fake.tex==71&&Fake.blend&&Fake.textured&&Fake.src==5&&Fake.dst==6,"particle preserves preBatch material and installs blend function");
        }
    }
    public static void main(String[] ignored)throws Throwable{
        new GlBridge().verifyBindings(); // signature compatibility with pinned lwjgl.jar, no native GL call
        ring(false,false);ring(false,true);ring(true,false);
        setup();begin();for(int i=0;i<50;i++)submit(12,771,false,0xaaff0010+i);
        need(Fake.trace.isEmpty(),"delayed");RenderBatch.barrierBeforeOpaque();
        need(Fake.trace.equals(List.of("200:12:770:771:10497:10497:true"))&&Fake.bytes==4000&&Fake.orphan==1,"50 -> 1");
        need(Fake.cu==.75f&&Fake.cv==.25f&&Fake.currentColor==0xaaff0041&&!Fake.blend,"vanilla post");restore();
        Fake.program=11;Fake.fbo=8;Fake.blend=true;Fake.src=9;Fake.dst=2;
        RenderBatch.barrierBeforeOpaque();RenderBatch.enterScope();need(!RenderBatch.active(),"opaque nest");
        RenderBatch.exitScope();RenderBatch.barrierAfterOpaque();RenderBatch.barrierAfterOpaque();RenderBatch.exitScope();
        need(Fake.program==11&&Fake.fbo==8&&Fake.blend&&Fake.src==9&&Fake.dst==2,"callback state preserved");restore();
        Fake.program=0;RenderBatch.enterScope();need(!RenderBatch.active(),"FBO fail-open");RenderBatch.exitScope();
        Fake.fbo=0;Fake.program=9;invalidate();RenderBatch.enterScope();need(!RenderBatch.active(),"shader fail-open");RenderBatch.exitScope();
        setup();begin();submit(11,771,true,1);submit(12,771,true,2);submit(12,1,true,3);submit(12,1,false,4);
        RuntimeException ex=new RuntimeException("opaque callback identity");
        try{RenderBatch.barrierBeforeOpaque();try{throw ex;}finally{RenderBatch.barrierAfterOpaque();}}catch(RuntimeException got){need(got==ex,"exception identity");}
        RenderBatch.exitScope();need(Fake.trace.equals(List.of("4:11:770:771:33071:33071:true","4:12:770:771:33071:33071:true","4:12:770:1:33071:33071:true","4:12:770:1:10497:10497:true")),"key order");restore();
        setup();begin();for(int i=0;i<4100;i++)submit(7,1,false,0x11);
        RenderBatch.exitScope();need(Fake.trace.size()==2&&Fake.trace.get(0).startsWith("16384:")&&Fake.trace.get(1).startsWith("16:"),"capacity split");
        setup();Fake.caps.OpenGL15=false;RenderBatch.enterScope();need(!RenderBatch.active(),"missing GL15");RenderBatch.exitScope();
        Fake.caps=new Caps();invalidate();begin();submit(5,771,false,7);Fake.caps=new Caps();RenderBatch.exitScope();need(Fake.trace.isEmpty(),"old generation dumped");
        begin();submit(10,1,false,9);RenderBatch.exitScope();need(Fake.trace.size()==1,"context rebuild");restore();
        setup();Fake.caps.OpenGL30=Fake.caps.OpenGL31=Fake.caps.OpenGL32=false;
        begin();submit(12,1,true,1);RenderBatch.exitScope();restore();need(Fake.trace.size()==1,"legacy client stack");
        String old=System.getProperty("combatturbo.render.forceNoVBO");
        try{System.setProperty("combatturbo.render.forceNoVBO","true");setup();RenderBatch.enterScope();need(!RenderBatch.active(),"forceNoVBO");RenderBatch.exitScope();}
        finally{if(old==null)System.clearProperty("combatturbo.render.forceNoVBO");else System.setProperty("combatturbo.render.forceNoVBO",old);}
        Fake.display=false;invalidate();RenderBatch.enterScope();need(!RenderBatch.active(),"no display");RenderBatch.exitScope();
        System.out.println("PASS real lwjgl.jar binding descriptors; production bridge + mock native state: GL30/ARB/legacy ring wrap, one-time VAO arrays, 50 sprites -> 1 GL_QUADS/4000B, 4096+4 capacity, texture/blend/clamp ordering, VAO/client-stack restoration, opaque/failure/context loss");
    }
}