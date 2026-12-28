package dev.likeazusa2.mekanismarmory.client.machine;

import com.mojang.math.Axis;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import org.joml.Matrix4f;
import org.joml.Vector4f;

/** Project the six face edges and neighbor using the completed world camera. No shader or depth state changes. */
final class PipeFacePreview {
    private final Matrix4f view = new Matrix4f();
    private final Vector4f point = new Vector4f();
    private final float[] px = new float[14], py = new float[14];
    private Direction front;
    private final Level level = Minecraft.getInstance().level;
    private float x, y, z;
    private boolean valid;

    void capture(RenderLevelStageEvent event, BlockPos pos) {
        valid = false;
        if (level == null || level != Minecraft.getInstance().level || !level.hasChunkAt(pos)) return;
        var eye = event.getCamera().getPosition();
        if (pos.distToCenterSqr(eye) > 144) return;
        view.set(event.getProjectionMatrix()).mul(event.getModelViewMatrix());
        x = (float)(pos.getX() + .5 - eye.x);
        y = (float)(pos.getY() + .5 - eye.y);
        z = (float)(pos.getZ() + .5 - eye.z);
        valid = true;
    }

    Direction front() {
        if (front == null) {
            float yaw = Minecraft.getInstance().gameRenderer.getMainCamera().getYRot();
            front = Direction.fromYRot(yaw).getOpposite();
        }
        return front;
    }

    Direction relative(int index) {
        return switch(index) {
            case 0 -> Direction.UP;
            case 1 -> front().getClockWise();
            case 2 -> front();
            case 3 -> front().getCounterClockWise();
            case 4 -> front().getOpposite();
            default -> Direction.DOWN;
        };
    }

    private boolean project(GuiGraphics g, int index, float dx, float dy, float dz) {
        point.set(x+dx, y+dy, z+dz, 1).mul(view);
        if (!point.isFinite() || point.w < .05F) return false;
        px[index] = (1 + point.x / point.w) * .5F * g.guiWidth();
        py[index] = (1 - point.y / point.w) * .5F * g.guiHeight();
        return true;
    }

    private void edge(GuiGraphics g, int a, int b, int color) {
        float dx = px[b] - px[a], dy = py[b] - py[a];
        int length = Math.round((float)Math.sqrt(dx*dx+dy*dy));
        if (length < 1) return;
        var pose = g.pose();
        pose.pushPose();
        pose.translate(px[a],py[a],0);
        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(dy,dx)));
        g.fill(0,-1,length,2,0x80000000);
        g.fill(0,0,length,1,color);
        pose.popPose();
    }

    void draw(GuiGraphics g, BlockPos pos, Direction side, int mode) {
        if (!valid || level != Minecraft.getInstance().level) return;
        valid = false;
        float dx = side.getStepX(), dy = side.getStepY(), dz = side.getStepZ();
        int color = mode == 3 ? RadioDrawing.OUT : mode == 1 || mode == 2 ? RadioDrawing.IN : RadioDrawing.ON;
        for (int i=0; i<4; i++) {
            float a = (i & 1)==0 ? -.215F : .215F, b = (i & 2)==0 ? -.215F : .215F;
            if (!project(g,8+i, dx!=0 ? dx*.25F : a, dy!=0 ? dy*.25F : dx!=0 ? a : b, dz!=0 ? dz*.25F : b)) return;
        }
        for (int i=8; i<12; i++) for (int bit=1; bit<=2; bit*=2) if ((i&bit)==0) edge(g,i,i|bit,color);
        var adjacent = pos.relative(side);
        if (!level.hasChunkAt(adjacent) || level.isEmptyBlock(adjacent)) return;
        for (int i=0; i<8; i++) {
            if (!project(g,i,dx+((i&1)==0?-.502F:.502F),dy+((i&2)==0?-.502F:.502F),dz+((i&4)==0?-.502F:.502F))) return;
        }
        for (int i=0; i<8; i++) for (int bit=1; bit<=4; bit*=2) if ((i&bit)==0) edge(g,i,i|bit,color);
        if (mode<1 || mode>3 || !project(g,12,dx*.25F,dy*.25F,dz*.25F) || !project(g,13,dx,dy,dz)) return;
        int a = mode==3 ? 12 : 13, b = mode==3 ? 13 : 12;
        float w=px[b]-px[a], h=py[b]-py[a];
        int length=Math.round((float)Math.sqrt(w*w+h*h));
        if (length<10) return;
        var pose=g.pose();
        pose.pushPose();
        pose.translate(px[a],py[a],1);
        pose.mulPose(Axis.ZP.rotation((float)Math.atan2(h,w)));
        g.fill(0,-1,length,2,0xAA101010);
        RadioDrawing.arrow(g,0,0,length,true,color,-1);
        pose.popPose();
    }
}
