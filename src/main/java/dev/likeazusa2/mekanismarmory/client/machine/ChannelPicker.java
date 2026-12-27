package dev.likeazusa2.mekanismarmory.client.machine;

import java.util.function.Consumer;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;

/** Shared, screen-scoped query state. Changing filters invalidates outstanding replies immediately. */
final class ChannelPicker {
    private static int serial;
    private int request, delay;
    int page;
    String prefix="",details="";
    CompoundTag data=new CompoundTag();

    ChannelPicker() { refresh(0); }

    static Component text(String key,Object... args) {
        return Component.translatable("gui.mekanismarmory.quick."+key,args);
    }

    void refresh(int wait) {
        request=++serial;
        delay=wait;
        data=new CompoundTag();
    }

    void search(String value) {
        prefix=value.strip();
        page=0;
        refresh(4);
    }

    void turn(int step) {
        if(page+step>=0 && page+step<data.getInt("pages")) {
            page+=step;
            refresh(0);
        }
    }

    void tick(Consumer<CompoundTag> send) {
        if(delay-->0)return;
        var q=new CompoundTag();
        q.putInt("request",request);
        q.putInt("page",page);
        q.putString("prefix",prefix);
        q.putString("details",details);
        send.accept(q);
        delay=19;
    }

    boolean receive(CompoundTag next) {
        if(next.getInt("request")!=request || next.equals(data))return false;
        data=next;
        page=data.getInt("page");
        return true;
    }

    ListTag rows() {return data.getList("rows",Tag.TAG_COMPOUND);}
    CompoundTag row(int index) {return rows().getCompound(index);}

    CompoundTag suggestion() {
        if(!prefix.isEmpty() || data.getInt("pages")!=1)return null;
        CompoundTag only=null;
        for(int i=0;i<rows().size();i++) {
            var row=row(i);
            if(row.getInt("size")>5)return null;
            if(row.getString("state").equals("ready")) {
                if(only!=null)return null;
                only=row;
            }
        }
        return only;
    }

    static Component peer(CompoundTag row) {
        String block=row.getString("peer");
        return row.getInt("size")>1 ? ChannelBrowser.text("members",row.getInt("size")) :
              block.isEmpty()?ChannelBrowser.text("offline"):Component.translatable(block);
    }

    static Component state(CompoundTag row) {
        String state=row.getString("state");
        return switch(state) {
            case "offline","radio_disabled" -> ChannelBrowser.text(state);
            case "" -> text("waiting");
            default -> text(state);
        };
    }

    static Component title(CompoundTag row) {
        return Component.literal(row.getString("name")+"  ·  ").append(state(row));
    }

    static Component live(CompoundTag row,String kind) {
        double rate=row.getDouble("rate");
        if(!row.getString("localReason").isEmpty())return text(row.getString("localReason"));
        if(rate>0)return text("moving",ChannelBrowser.speed(kind,rate));
        if(!row.getString("state").equals("ready"))return state(row);
        return text(row.getInt("size")==2 && !row.getString("reason").isEmpty()?row.getString("reason"):"idle");
    }

    Component pagination() {return Component.literal((page+1)+" / "+Math.max(1,data.getInt("pages")));}
}
