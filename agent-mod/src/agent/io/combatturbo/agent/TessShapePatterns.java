package io.combatturbo.agent;

/** Symbolic ASM contracts: no byte hashes or constant-pool indices. Branches target instruction indices. */
final class TessShapePatterns {
    static String expected(String owner,String key){return switch(owner+"#"+key){
        case "com/fs/starfarer/util/Object#<init>([D)V" -> """
            access 0
            ALOAD 0
            INVOKESPECIAL java/lang/Object <init> ()V
            ALOAD 0
            ALOAD 1
            PUTFIELD com/fs/starfarer/util/Object super [D
            RETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/Tesselator#o00000(Lcom/fs/starfarer/combat/E/o0OO;)Ljava/util/List;" -> """
            access 9
            NEW java/util/ArrayList
            DUP
            INVOKESPECIAL java/util/ArrayList <init> ()V
            ASTORE 1
            ALOAD 1
            NEW org/lwjgl/util/vector/Vector2f
            DUP
            ALOAD 0
            GETFIELD com/fs/starfarer/combat/E/o0OO origSegments Ljava/util/List;
            ICONST_0
            INVOKEINTERFACE java/util/List get (I)Ljava/lang/Object; interface
            CHECKCAST com/fs/starfarer/combat/E/o0OO$o
            GETFIELD com/fs/starfarer/combat/E/o0OO$o p1 Lorg/lwjgl/util/vector/Vector2f;
            INVOKESPECIAL org/lwjgl/util/vector/Vector2f <init> (Lorg/lwjgl/util/vector/ReadableVector2f;)V
            INVOKEINTERFACE java/util/List add (Ljava/lang/Object;)Z interface
            POP
            ALOAD 0
            GETFIELD com/fs/starfarer/combat/E/o0OO origSegments Ljava/util/List;
            INVOKEINTERFACE java/util/List iterator ()Ljava/util/Iterator; interface
            ASTORE 3
            GOTO 33
            ALOAD 3
            INVOKEINTERFACE java/util/Iterator next ()Ljava/lang/Object; interface
            CHECKCAST com/fs/starfarer/combat/E/o0OO$o
            ASTORE 2
            ALOAD 1
            NEW org/lwjgl/util/vector/Vector2f
            DUP
            ALOAD 2
            GETFIELD com/fs/starfarer/combat/E/o0OO$o p2 Lorg/lwjgl/util/vector/Vector2f;
            INVOKESPECIAL org/lwjgl/util/vector/Vector2f <init> (Lorg/lwjgl/util/vector/ReadableVector2f;)V
            INVOKEINTERFACE java/util/List add (Ljava/lang/Object;)Z interface
            POP
            ALOAD 3
            INVOKEINTERFACE java/util/Iterator hasNext ()Z interface
            IFNE 21
            ALOAD 1
            ARETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/Tesselator#o00000(Lcom/fs/starfarer/combat/E/o0OO;FFF)V" -> """
            access 9
            INVOKESTATIC org/lwjgl/util/glu/GLU gluNewTess ()Lorg/lwjgl/util/glu/GLUtessellator;
            CHECKCAST org/lwjgl/util/glu/tessellation/GLUtessellatorImpl
            ASTORE 4
            NEW com/fs/starfarer/util/oo0O
            DUP
            INVOKESPECIAL com/fs/starfarer/util/oo0O <init> ()V
            ASTORE 5
            ALOAD 4
            LDC Integer 100101
            ALOAD 5
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessCallback (ILorg/lwjgl/util/glu/GLUtessellatorCallback;)V
            ALOAD 4
            LDC Integer 100100
            ALOAD 5
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessCallback (ILorg/lwjgl/util/glu/GLUtessellatorCallback;)V
            ALOAD 4
            LDC Integer 100102
            ALOAD 5
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessCallback (ILorg/lwjgl/util/glu/GLUtessellatorCallback;)V
            ALOAD 4
            LDC Integer 100105
            ALOAD 5
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessCallback (ILorg/lwjgl/util/glu/GLUtessellatorCallback;)V
            ALOAD 4
            LDC Integer 100140
            LDC Double 100130.0
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessProperty (ID)V
            ALOAD 4
            ACONST_NULL
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessBeginPolygon (Ljava/lang/Object;)V
            ALOAD 4
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessBeginContour ()V
            ALOAD 0
            INVOKESTATIC com/fs/starfarer/util/Tesselator o00000 (Lcom/fs/starfarer/combat/E/o0OO;)Ljava/util/List;
            ASTORE 6
            ALOAD 6
            INVOKEINTERFACE java/util/List size ()I interface
            BIPUSH 6
            MULTIANEWARRAY [[D 2
            ASTORE 7
            ICONST_0
            ISTORE 8
            GOTO 92
            ALOAD 6
            ILOAD 8
            INVOKEINTERFACE java/util/List get (I)Ljava/lang/Object; interface
            CHECKCAST org/lwjgl/util/vector/Vector2f
            ASTORE 9
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_0
            ALOAD 9
            GETFIELD org/lwjgl/util/vector/Vector2f x F
            F2D
            DASTORE
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_1
            ALOAD 9
            GETFIELD org/lwjgl/util/vector/Vector2f y F
            F2D
            DASTORE
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_2
            DCONST_0
            DASTORE
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_3
            FLOAD 1
            F2D
            DASTORE
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_4
            FLOAD 2
            F2D
            DASTORE
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_5
            FLOAD 3
            F2D
            DASTORE
            IINC 8 1
            ILOAD 8
            ALOAD 6
            INVOKEINTERFACE java/util/List size ()I interface
            IF_ICMPLT 43
            ICONST_0
            ISTORE 8
            GOTO 112
            ALOAD 4
            ALOAD 7
            ILOAD 8
            AALOAD
            ICONST_0
            NEW com/fs/starfarer/util/Object
            DUP
            ALOAD 7
            ILOAD 8
            AALOAD
            INVOKESPECIAL com/fs/starfarer/util/Object <init> ([D)V
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessVertex ([DILjava/lang/Object;)V
            IINC 8 1
            ILOAD 8
            ALOAD 6
            INVOKEINTERFACE java/util/List size ()I interface
            IF_ICMPLT 99
            ALOAD 4
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessEndContour ()V
            ALOAD 4
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluTessEndPolygon ()V
            ALOAD 4
            INVOKEVIRTUAL org/lwjgl/util/glu/tessellation/GLUtessellatorImpl gluDeleteTess ()V
            RETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/oo0O#<init>()V" -> """
            access 1
            ALOAD 0
            INVOKESPECIAL org/lwjgl/util/glu/GLUtessellatorCallbackAdapter <init> ()V
            RETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/oo0O#begin(I)V" -> """
            access 1
            ILOAD 1
            INVOKESTATIC org/lwjgl/opengl/GL11 glBegin (I)V
            RETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/oo0O#end()V" -> """
            access 1
            INVOKESTATIC org/lwjgl/opengl/GL11 glEnd ()V
            RETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/oo0O#vertex(Ljava/lang/Object;)V" -> """
            access 1
            ALOAD 1
            CHECKCAST com/fs/starfarer/util/Object
            ASTORE 2
            ALOAD 2
            GETFIELD com/fs/starfarer/util/Object super [D
            ICONST_0
            DALOAD
            ALOAD 2
            GETFIELD com/fs/starfarer/util/Object super [D
            ICONST_1
            DALOAD
            ALOAD 2
            GETFIELD com/fs/starfarer/util/Object super [D
            ICONST_2
            DALOAD
            INVOKESTATIC org/lwjgl/opengl/GL11 glVertex3d (DDD)V
            ALOAD 2
            GETFIELD com/fs/starfarer/util/Object super [D
            ICONST_3
            DALOAD
            ALOAD 2
            GETFIELD com/fs/starfarer/util/Object super [D
            ICONST_4
            DALOAD
            ALOAD 2
            GETFIELD com/fs/starfarer/util/Object super [D
            ICONST_5
            DALOAD
            INVOKESTATIC org/lwjgl/opengl/GL11 glColor3d (DDD)V
            RETURN
            """.stripTrailing();
        case "com/fs/starfarer/util/oo0O#combine([D[Ljava/lang/Object;[F[Ljava/lang/Object;)V" -> """
            access 1
            ICONST_0
            ISTORE 5
            GOTO 44
            BIPUSH 6
            NEWARRAY 7
            ASTORE 6
            ALOAD 6
            ICONST_0
            ALOAD 1
            ICONST_0
            DALOAD
            DASTORE
            ALOAD 6
            ICONST_1
            ALOAD 1
            ICONST_1
            DALOAD
            DASTORE
            ALOAD 6
            ICONST_2
            ALOAD 1
            ICONST_2
            DALOAD
            DASTORE
            ALOAD 6
            ICONST_3
            DCONST_1
            DASTORE
            ALOAD 6
            ICONST_4
            DCONST_1
            DASTORE
            ALOAD 6
            ICONST_5
            DCONST_1
            DASTORE
            ALOAD 4
            ILOAD 5
            NEW com/fs/starfarer/util/Object
            DUP
            ALOAD 6
            INVOKESPECIAL com/fs/starfarer/util/Object <init> ([D)V
            AASTORE
            IINC 5 1
            ILOAD 5
            ALOAD 4
            ARRAYLENGTH
            IF_ICMPLT 3
            RETURN
            """.stripTrailing();
        case "org/lwjgl/util/vector/Vector2f#<init>(Lorg/lwjgl/util/vector/ReadableVector2f;)V" -> """
            access 1
            ALOAD 0
            INVOKESPECIAL org/lwjgl/util/vector/Vector <init> ()V
            ALOAD 0
            ALOAD 1
            INVOKEVIRTUAL org/lwjgl/util/vector/Vector2f set (Lorg/lwjgl/util/vector/ReadableVector2f;)Lorg/lwjgl/util/vector/Vector2f;
            POP
            RETURN
            """.stripTrailing();
        case "org/lwjgl/util/vector/Vector2f#set(Lorg/lwjgl/util/vector/ReadableVector2f;)Lorg/lwjgl/util/vector/Vector2f;" -> """
            access 1
            ALOAD 0
            ALOAD 1
            INVOKEINTERFACE org/lwjgl/util/vector/ReadableVector2f getX ()F interface
            PUTFIELD org/lwjgl/util/vector/Vector2f x F
            ALOAD 0
            ALOAD 1
            INVOKEINTERFACE org/lwjgl/util/vector/ReadableVector2f getY ()F interface
            PUTFIELD org/lwjgl/util/vector/Vector2f y F
            ALOAD 0
            ARETURN
            """.stripTrailing();
        case "org/lwjgl/util/vector/Vector2f#getX()F" -> """
            access 17
            ALOAD 0
            GETFIELD org/lwjgl/util/vector/Vector2f x F
            FRETURN
            """.stripTrailing();
        case "org/lwjgl/util/vector/Vector2f#getY()F" -> """
            access 17
            ALOAD 0
            GETFIELD org/lwjgl/util/vector/Vector2f y F
            FRETURN
            """.stripTrailing();
        default -> "";
    };}
}
