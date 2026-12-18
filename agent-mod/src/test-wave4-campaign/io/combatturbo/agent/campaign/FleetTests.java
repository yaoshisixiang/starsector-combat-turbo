package io.combatturbo.agent.campaign;

import java.util.*;

public final class FleetTests {
    private record F(int id,float x,float y,float r,int target,boolean station,boolean battle) {}
    private record Result(List<String> events,int checks,int sum) {}
    private static volatile int sink;
    private static FleetBroadphase plan(List<F> f, boolean fast) {
        int n=f.size();
        float[] x=new float[n], y=new float[n], r=new float[n];
        int[] target=new int[n];
        boolean[] special=new boolean[n];
        Map<Integer,Integer> ids=new HashMap<>();
        for(int i=0;i<n;i++)ids.put(f.get(i).id,i);
        for(int i=0;i<n;i++){
            F a=f.get(i); x[i]=a.x;y[i]=a.y;r[i]=a.r;
            target[i]=ids.getOrDefault(a.target,-1);special[i]=a.station||a.battle;
        }
        return FleetBroadphase.make(x,y,r,target,special,fast);
    }
    private static float distance(F a,F b){
        float dx=a.x-b.x,dy=a.y-b.y;
        return (float)Math.sqrt(dx*dx+dy*dy);
    }
    private static Result execute(List<F> original,boolean optimized,boolean fast,boolean mutate) {
        List<F> f=new ArrayList<>(original);
        var events=new ArrayList<String>();
        FleetBroadphase g=optimized && f.size()>=16?plan(f,fast):null;
        int checks=0,sum=0;
        for(int i=0;i<f.size();i++){
            F a=f.get(i);
            for(int j=i+1;(j=FleetBroadphase.next(g,i,j))<f.size();j++){
                F b=f.get(j);
                checks++;
                float d=distance(a,b),r=a.r+b.r;if(fast)r+=1000f;
                boolean t=a.target==b.id||b.target==a.id;
                // Keep vanilla fallback even for far pairs whose distance is irrelevant
                // to support and whose callback can mutate later comparisons.
                if(a.battle^b.battle) {
                    g=null;
                    if((a.battle?b.station:a.station)){
                        events.add("support:"+a.id+":"+b.id);continue;
                    }
                    if(t){events.add("reinforce:"+a.id+":"+b.id);continue;}
                }
                if(t){
                    g=null;
                    if(d<r) {
                        events.add("init:"+a.id+":"+b.id);sum+=31*a.id+b.id;
                        if(mutate && f.size()==200) {
                            f.remove(j);
                            F z=f.get(f.size()-1);
                            f.set(f.size()-1,new F(z.id,a.x+1,a.y,z.r,a.id,false,false));
                        }
                    }
                }
            }
        }
        return new Result(events,checks,sum);
    }

    private static List<F> fixtures(int seed, boolean dense, boolean exceptional) {
        var rnd=new Random(seed); var f=new ArrayList<F>();
        for(int i=0;i<200;i++){
            float x=dense?rnd.nextInt(400)-200:rnd.nextInt(30_000)-15_000;
            float y=dense?rnd.nextInt(400)-200:rnd.nextInt(30_000)-15_000;
            f.add(new F(i,x,y,1+rnd.nextInt(100),exceptional?rnd.nextInt(201):-1,false,false));
        }
        if(exceptional){
            f.set(0,new F(0,-301,-155,50,1,false,false));
            f.set(1,new F(1,-202,-155,50,0,false,false));
            f.set(2,new F(2,-1000,-1000,50,3,false,false));
            f.set(3,new F(3,-900,-1000,50,2,false,false)); // strict radius equality
            f.set(4,new F(4,-2000,2000,1,-1,false,true));
            f.set(5,new F(5,5000,5000,1,-1,true,false)); // far station support
            f.set(6,new F(6,8000,-8000,1,4,false,false)); // far reinforcement
        }
        return f;
    }

    private static void require(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    // The 0:1 target pair enters the near path. Its listener changes
    // order, membership, coordinates and battle state in the live unvisited suffix.
    private static List<String> near(boolean accelerated,boolean targetGuard,boolean nearGuard){
        var f=new ArrayList<F>();for(int i=0;i<80;i++)f.add(new F(i,i==1?1:1000*i,0,5,i==0?1:-1,false,false));
        FleetBroadphase g=accelerated?plan(f,false):null;
        var events=new ArrayList<String>();
        for(int i=0;i<f.size();i++){F a=f.get(i);
            for(int j=i+1;(j=FleetBroadphase.next(g,i,j))<f.size();j++){F b=f.get(j);
                if(a.target!=b.id&&b.target!=a.id)continue; // RC8 pc 939 jumps to 1487
                if(targetGuard)g=null;
                if(distance(a,b)>=a.r+b.r)continue;
                events.add(a.id+":"+b.id);
                if(nearGuard)g=null;
                if(a.id==0&&b.id==1){
                    Collections.swap(f,6,16);f.remove(8);
                    for(int slot:List.of(6,17)){F old=f.get(slot);f.set(slot,new F(old.id,2,0,5,0,false,slot==17));}
                    f.add(new F(900,1,0,5,0,false,false));
                }
            }
        }
        return events;
    }
    public static void run() {
        var nearRef=near(false,false,false);
        require(nearRef.contains("0:16")&&nearRef.contains("0:900")&&nearRef.equals(near(true,true,true)),"near callback parity");
        require(nearRef.equals(near(true,true,false))&&nearRef.equals(near(true,false,true)),"each invalidation independently sufficient on RC8");
        require(!nearRef.equals(near(true,false,false)),"negative control must expose stale grid");
        for(int k=0;k<80;k++) for(boolean fast:new boolean[]{false,true})
            for(boolean dense:new boolean[]{false,true}){
                var f=fixtures(k,dense,true);
                Result a=execute(f,false,fast,true), b=execute(f,true,fast,true);
                require(a.events.equals(b.events)&&a.sum==b.sum,"ordered side effects seed "+k);
                if(!fast)require(!a.events.contains("init:2:3"),"strict boundary");
                require(a.events.contains("support:4:5"),"station path");
                require(a.events.contains("reinforce:4:6"),"reinforcement path");
            }
        for(int k=0;k<120;k++) {
            var f=fixtures(k,k%2==0,false);
            boolean fast=k%3==0;
            FleetBroadphase g=plan(f,fast);
            for(int i=0;i<f.size();i++){
                BitSet chosen=new BitSet();
                for(int j=i+1;(j=FleetBroadphase.next(g,i,j))<f.size();j++)chosen.set(j);
                for(int j=i+1;j<f.size();j++){
                    F a=f.get(i),b=f.get(j);
                    float r=a.r+b.r;if(fast)r+=1000f;
                    require(!(distance(a,b)<r)||chosen.get(j),"spatial false negative");
                }
            }
        }
        var late=new ArrayList<F>();
        for(int i=0;i<200;i++)late.add(new F(i,i*5000f,-i*5000f,50,-1,false,false));
        late.set(20,new F(20,-10300,4200,50,170,false,false));
        late.set(170,new F(170,-10250,4200,50,20,false,false));
        Result lateRef=execute(late,false,false,true), lateGrid=execute(late,true,false,true);
        require(lateGrid.checks<lateRef.checks,"sparse prefix must actually prune before invalidation");
        require(lateRef.events.equals(List.of("init:20:170","init:20:199")) && lateGrid.events.equals(lateRef.events),
            "late callback removes fleet and moves another into the live unvisited suffix");

        require(FleetBroadphase.make(new float[]{Float.NaN},new float[1],new float[1],new int[]{-1},new boolean[1],false)==null,"unknown coordinate fallback");
        require(FleetBroadphase.build(new ArrayList<>(fixtures(0,false,false)))==null,"unknown class fallback");

        var input=fixtures(928,false,false);
        for(int i=0;i<100;i++){timed(input,false,1);timed(input,true,1);}
        long[] a=new long[9], b=new long[9];
        for(int i=0;i<a.length;i++){a[i]=timed(input,false,20);b[i]=timed(input,true,20);}
        Arrays.sort(a);Arrays.sort(b);
        int oldChecks=4*execute(input,false,false,false).checks, newChecks=4*execute(input,true,false,false).checks;
        require(oldChecks==79600 && newChecks<oldChecks/10,"sparse 200 fleet candidate reduction");
        var disjoint=new ArrayList<F>();
        for(int i=0;i<200;i++)disjoint.add(new F(i,5000f*i,0,10,-1,false,false));
        int noContact=4*execute(disjoint,true,false,false).checks;
        require(noContact==0 && 4*execute(disjoint,false,false,false).checks==79600,"disjoint sparse reduction");
        System.out.println("PASS near-path mutation with negative control; disjoint 200 x4: 79600 -> 0 checks");
        System.out.printf(Locale.ROOT,"Fleet synthetic: 320 ordered scenario runs + 120 spatial coverage runs; 200 fleets x4, candidate checks %d -> %d, median %.3f -> %.3f ms (%.2fx; excludes game adapters)%n",
            oldChecks,newChecks,a[4]/2e7,b[4]/2e7,(double)a[4]/b[4]);
    }
    private static long timed(List<F> input,boolean optimized,int repeats) {
        long t=System.nanoTime();
        int acc=0;
        for(int i=0;i<repeats*4;i++)acc+=execute(input,optimized,false,false).checks;
        sink=acc;
        return System.nanoTime()-t;
    }
    public static void main(String[] args) throws Exception {
        run();
        if(args.length!=1)return;
        // Inspect jar resources only. No game class is ever instantiated or initialized.
        var loader=ClassLoader.getSystemClassLoader();
        {
            var patch=new FleetBroadphasePatch();
            var node=new org.objectweb.asm.tree.ClassNode();
            String name="com/fs/starfarer/campaign/BaseLocation";
            byte[] original;
            try(var in=loader.getResourceAsStream(name+".class")){original=in.readAllBytes();}
            new org.objectweb.asm.ClassReader(original).accept(node,0);
            var plan=patch.inspect(node);
            require(plan.matched(),plan.reason());
            plan=patch.inspectDependencies(loader,node,plan);
            require(plan.matched(),plan.reason());
            var config=Class.forName("io.combatturbo.agent.Config");
            var ctor=config.getDeclaredConstructor(Properties.class);
            ctor.setAccessible(true);
            Properties props=new Properties();
            props.setProperty("patch."+patch.id(),"true");
            var transformerCtor=io.combatturbo.agent.PatchEngine.class.getDeclaredConstructor(config,List.class);
            transformerCtor.setAccessible(true);
            var engine=transformerCtor.newInstance(ctor.newInstance(props),List.of(patch));
            require(engine.transform(loader,name,null,null,original)!=null,"RC8 PatchEngine rejected transition");
            System.out.println("Fleet RC8 PatchEngine: APPLIED; bytecode verified");
        }
    }
}



