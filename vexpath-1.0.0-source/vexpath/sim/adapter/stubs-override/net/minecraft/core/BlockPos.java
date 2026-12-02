package net.minecraft.core; import net.minecraft.world.phys.Vec3;
public class BlockPos extends Vec3i { public BlockPos(int x,int y,int z){super(x,y,z);} public static BlockPos containing(Vec3 v){return new BlockPos((int)Math.floor(v.x),(int)Math.floor(v.y),(int)Math.floor(v.z));} }
