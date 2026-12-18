package io.combatturbo.agent;
import io.combatturbo.agent.render.SpriteBatchPatch;
import io.combatturbo.agent.render.SpriteCarrierWitness;
import io.combatturbo.agent.render.EngineFlameBatchPatch;
import org.objectweb.asm.tree.*;
import java.nio.file.*;
import java.net.*;
import java.util.*;
import java.util.jar.*;

public final class SpriteAsmCheck {
    public static void main(String[] a)throws Exception {
        Path root=Path.of(a[0]);URL[] urls;
        try(var f=Files.list(root)){urls=f.filter(x->x.toString().endsWith(".jar"))
            .map(x->{try{return x.toUri().toURL();}catch(Exception e){throw new IllegalStateException(e);}}).toArray(URL[]::new);}
        try(var l=new URLClassLoader(urls,SpriteAsmCheck.class.getClassLoader())) {
            Properties p=new Properties();p.setProperty("patch.render-sprite-batch","true");
            var e=new PatchEngine(new Config(p),List.of(new SpriteBatchPatch()));
            var transformed=new HashMap<String,byte[]>();
            for(String name:List.of("com/fs/graphics/Sprite","com/fs/starfarer/renderers/damage/I","com/fs/starfarer/renderers/if","com/fs/starfarer/combat/entities/G",
                "com/fs/graphics/particle/DynamicParticleGroup","com/fs/graphics/particle/GenericTextureParticle",
                "com/fs/starfarer/renderers/fx/DetailedSmokeParticle","com/fs/starfarer/renderers/damage/ExplosionParticleSystem",
                "com/fs/starfarer/renderers/damage/DebrisParticleSystem","com/fs/starfarer/renderers/JitterRenderer",
                "com/fs/starfarer/renderers/O")){
                byte[] b;try(var r=l.getResourceAsStream(name+".class")){if(r==null)throw new AssertionError(name);b=r.readAllBytes();}
                byte[] c=e.transform(l,name,null,null,b);
                if(c==null)throw new AssertionError("not patched "+name);
                transformed.put(name,c);
                if(e.transform(l,name,null,null,c)!=null)throw new AssertionError("not idempotent "+name);
                System.out.printf("Sprite ASM verified: %s %d -> %d; retransform no-op%n",name,b.length,c.length);
            }
            SpriteCarrierWitness.run(l,transformed);
            io.combatturbo.agent.render.ParticleCarrierWitness.run(l,transformed);
            var flame=new EngineFlameBatchPatch();
            p.setProperty("patch."+flame.id(),"true");
            String g="com/fs/starfarer/combat/entities/G";
            var combined=new PatchEngine(new Config(p),List.of(new SpriteBatchPatch(),flame));
            byte[] raw;try(var r=l.getResourceAsStream(g+".class")){raw=r.readAllBytes();}
            byte[] both=combined.transform(ClassLoader.getSystemClassLoader(),g,null,null,raw);
            if(both==null)throw new AssertionError("combined patch returned no bytes");
            boolean owners=false;
            var parsed=BytecodeChecks.read(both);
            for(AnnotationNode an:parsed.invisibleAnnotations){
                if(an.desc.equals("Lio/combatturbo/agent/Ownership;") && an.values.get(1) instanceof List<?> ids)
                    owners=ids.containsAll(List.of("render-sprite-batch",flame.id()));
            }
            if(!owners || combined.transform(ClassLoader.getSystemClassLoader(),g,null,null,both)!=null)throw new AssertionError("combined ownership or retransformation");
            System.out.printf("Combined production-order Sprite -> Flame G patch verified: %d -> %d%n",raw.length,both.length);
        }
    }
}
