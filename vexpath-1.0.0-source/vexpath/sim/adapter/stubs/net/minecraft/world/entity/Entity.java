package net.minecraft.world.entity; import java.util.UUID; import net.minecraft.world.level.Level;
public class Entity { public double getX(){return 0;} public double getY(){return 0;} public double getZ(){return 0;} public UUID getUUID(){return null;}
 public Level level(){return null;} public boolean onGround(){return false;} public float distanceTo(Entity e){return 0;}
 public float getYRot(){return 0;} public void setXRot(float f){} public float getXRot(){return 0;} }
