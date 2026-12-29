package dev.likeazusa2.mekanismarmory.client.codex;

import java.util.List;
import java.util.function.Function;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.item.ItemStack;

/** Built once when opening a supported entry. No live inventory, level or network access. */
final class CodexDemo {
    private static final int GREEN=0xff49ffaa, BLUE=0xff55baff, GOLD=0xffffbd46, RED=0xffff6565;
    private static final int LINE=0xff405357, INK=0xff10191b, WHITE=0xffe4e8e6;
    private static final int[] ARC={20,20,20,20,20,19,19,19,18,18,17,17,16,15,14};
    enum Mode { FLOW, COMBINE, PORTS, START, OUTPUT, STOP, SET, AIM, FOLD, COIL, SPLIT }

    record Scene(String[] text, Mode mode, String left, String middle, String right) {
        // Localized fields: selector | left | middle | right | explanation.
        Scene(String key, Mode mode, String left, String middle, String right) {
            this(labels(key),mode,left,middle,right);
        }

        private static String[] labels(String key) {
            String[] fields=I18n.get("codex.mekanismarmory.ui.demo."+key).split("[|]",-1);
            // A partial resource pack translation should not prevent opening the journal.
            return fields.length==5?fields:new String[]{"?", "-", "-", "-", key};
        }
    }

    static List<Scene> scenes(String id) {
        return switch(id) {
            case "ch1_alloys_branch" -> List.of(
                  new Scene("ch1_alloys_branch.0", Mode.COMBINE, "-", "-", "alloy_carburized"),
                  new Scene("ch1_alloys_branch.1", Mode.COMBINE, "-", "-", "alloy_conductive"));
            case "ch1_processor" -> List.of(
                  new Scene("ch1_processor.0", Mode.FLOW, "annealed_steel", "precision_processor", "small_casing"),
                  new Scene("ch1_processor.1", Mode.FLOW, "soft_tip_blank", "precision_processor", "normal_tip"));
            case "ch1_assembler" -> List.of(
                  new Scene("ch1_assembler.0", Mode.COMBINE, "small_casing", "normal_tip", "round_normal"),
                  new Scene("ch1_assembler.1", Mode.SET, "light_magazine_body", "magazine_spring", "magazine_follower"));
            case "ch1_ammo_packs" -> List.of(
                  new Scene("ch1_ammo_packs.0", Mode.FLOW, "magazine_normal", "meka_ap01", "meka_rifle"),
                  new Scene("ch1_ammo_packs.1", Mode.STOP, "magazine_normal", "meka_ap01", "meka_rifle"));
            case "ch2_ammo_craft" -> List.of(
                  new Scene("ch2_ammo_craft.0", Mode.FLOW, "round_normal", "magazine_normal", "meka_rifle"),
                  new Scene("ch2_ammo_craft.1", Mode.FLOW, "round_starpiercer", "meka_sniper_magazine", "meka_sniper"),
                  new Scene("ch2_ammo_craft.2", Mode.FLOW, "round_star_pulse", "magazine_star", "meka_pistol"));
            case "ch2_rifle" -> List.of(
                  new Scene("ch2_rifle.0", Mode.FLOW, "module_kinetic_firing_unit", "magazine_normal", "meka_rifle"),
                  new Scene("ch2_rifle.1", Mode.FLOW, "round_armor_piercing", "magazine_normal", "meka_rifle"),
                  new Scene("ch2_rifle.2", Mode.FLOW, "round_explosive", "magazine_normal", "meka_rifle"));
            case "ch2_sniper" -> List.of(
                  new Scene("ch2_sniper.0", Mode.STOP, "meka_sniper", "-", "-"),
                  new Scene("ch2_sniper.1", Mode.FLOW, "meka_sniper", "-", "round_starpiercer"));
            case "ch2_pistol" -> List.of(
                  new Scene("ch2_pistol.0", Mode.AIM, "-", "-", "-"),
                  new Scene("ch2_pistol.1", Mode.AIM, "-", "-", "-"),
                  new Scene("ch2_pistol.2", Mode.AIM, "-", "-", "-"));
            case "ch3_tier_alloys" -> List.of(
                  new Scene("ch3_tier_alloys.0", Mode.COMBINE, "alloy_radiant", "enriched_polonium", "alloy_resonant"),
                  new Scene("ch3_tier_alloys.1", Mode.COMBINE, "alloy_resonant", "enriched_antimatter", "alloy_phase"),
                  new Scene("ch3_tier_alloys.2", Mode.COMBINE, "alloy_phase", "enriched_dark_matter", "alloy_singularity"));
            case "ch3_factories" -> List.of(
                  new Scene("ch3_factories.0", Mode.COMBINE, "radiant_smelting_factory", "resonant_tier_installer", "resonant_smelting_factory"),
                  new Scene("ch3_factories.1", Mode.COMBINE, "resonant_smelting_factory", "phase_tier_installer", "phase_smelting_factory"),
                  new Scene("ch3_factories.2", Mode.COMBINE, "phase_smelting_factory", "singularity_tier_installer", "singularity_smelting_factory"));
            case "ch3_storage" -> List.of(
                  new Scene("ch3_storage.0", Mode.FLOW, "round_normal", "radiant_logistical_transporter", "radiant_bin"),
                  new Scene("ch3_storage.1", Mode.FLOW, "industrial_electric_pump", "radiant_mechanical_pipe", "radiant_fluid_tank"),
                  new Scene("ch3_storage.2", Mode.FLOW, "electrolytic_casing", "radiant_pressurized_tube", "radiant_chemical_tank"));
            case "ch3_pump" -> List.of(
                  new Scene("ch3_pump.0", Mode.FLOW, "-", "industrial_electric_pump", "radiant_fluid_tank"),
                  new Scene("ch3_pump.1", Mode.FLOW, "radiant_energy_cube", "radiant_universal_cable", "industrial_electric_pump"));
            case "ch3_electrolysis" -> List.of(
                  new Scene("ch3_electrolysis.0", Mode.SPLIT, "-", "-", "-"),
                  new Scene("ch3_electrolysis.1", Mode.SPLIT, "-", "-", "-"),
                  new Scene("ch3_electrolysis.2", Mode.SPLIT, "-", "-", "-"));
            case "ch3_distill_rotary" -> List.of(
                  new Scene("ch3_distill_rotary.0", Mode.FLOW, "-", "distillation_casing", "radiant_chemical_tank"),
                  new Scene("ch3_distill_rotary.1", Mode.FLOW, "radiant_fluid_tank", "phase_rotary_casing", "radiant_chemical_tank"),
                  new Scene("ch3_distill_rotary.2", Mode.FLOW, "radiant_chemical_tank", "phase_rotary_casing", "radiant_fluid_tank"));
            case "ch4_fusion" -> List.of(
                  new Scene("ch4_fusion.0", Mode.COMBINE, "-", "-", "antimatter_fusion_reactor_core"),
                  new Scene("ch4_fusion.1", Mode.FLOW, "radiant_energy_cube", "antimatter_fusion_reactor_core", "radiant_universal_cable"));
            case "ch4_synthesis" -> List.of(
                  new Scene("ch4_synthesis.0", Mode.COIL, "-", "-", "-"),
                  new Scene("ch4_synthesis.1", Mode.COIL, "-", "-", "-"),
                  new Scene("ch4_synthesis.2", Mode.COIL, "-", "-", "-"));
            case "ch4_condenser" -> List.of(
                  new Scene("ch4_condenser.0", Mode.PORTS, "-", "-", "-"),
                  new Scene("ch4_condenser.1", Mode.FLOW, "-", "-", "dark_matter_seed"));
            case "ch4_lunar" -> List.of(
                  new Scene("ch4_lunar.0", Mode.COMBINE, "-", "-", "-"),
                  new Scene("ch4_lunar.1", Mode.STOP, "dark_matter_condenser_array_emitter", "-", "radiant_chemical_tank"));
            case "ch4_corona" -> List.of(
                  new Scene("ch4_corona.0", Mode.START, "radiant_energy_cube", "-", "corona_focusing_pole"),
                  new Scene("ch4_corona.1", Mode.OUTPUT, "corona_focusing_pole", "radiant_universal_cable", "radiant_energy_cube"));
            case "ch5_horizon_anchor" -> List.of(
                  new Scene("ch5_horizon_anchor.0", Mode.FLOW, "radiant_energy_cube", "meka_omega_bodyarmor", "module_event_horizon_unit"),
                  new Scene("ch5_horizon_anchor.1", Mode.FLOW, "radiant_energy_cube", "meka_omega_bodyarmor", "module_continuity_anchor_unit"));
            case "ch5_fold" -> List.of(
                  new Scene("ch5_fold.0", Mode.FOLD, "-", "-", "-"),
                  new Scene("ch5_fold.1", Mode.FOLD, "-", "-", "-"));
            case "ch5_tactical_servo" -> List.of(
                  new Scene("ch5_tactical_servo.0", Mode.AIM, "-", "-", "-"),
                  new Scene("ch5_tactical_servo.1", Mode.AIM, "-", "-", "-"));
            case "ch5_full_kit" -> List.of(
                  new Scene("ch5_full_kit.0", Mode.SET, "module_tactical_analysis_unit", "meka_omega_helmet", "module_fire_control_servo_unit"),
                  new Scene("ch5_full_kit.1", Mode.SET, "module_event_horizon_unit", "meka_omega_bodyarmor", "module_continuity_anchor_unit"),
                  new Scene("ch5_full_kit.2", Mode.SET, "module_phase_isolation_unit", "meka_omega_leggings", "module_inertial_lock_unit"),
                  new Scene("ch5_full_kit.3", Mode.FLOW, "radiant_energy_cube", "meka_omega_boots", "module_vector_fold_unit"));
            case "ch6_outpost" -> List.of(
                  new Scene("ch6_outpost.0", Mode.FLOW, "-", "emergency_return_beacon", "-"),
                  new Scene("ch6_outpost.1", Mode.FLOW, "-", "-", "-"));
            default -> List.of();
        };
    }

    private static void box(GuiGraphics g,int x,int y,int width,int height,int color) {
        g.fill(x,y,x+width,y+height,color);
        g.fill(x+1,y+1,x+width-1,y+height-1,INK);
    }

    private static void link(GuiGraphics g,int x,int phase,int color) {
        g.fill(x,29,x+14,30,color);
        for(int i=0;i<4;i++)g.fill(x+14-i,29-i,x+15-i,30+i,color);
        g.fill(x+phase,28,x+phase+2,31,WHITE);
    }

    private static void node(GuiGraphics g,Font font,Function<String,ItemStack> icon,int x,String name,String path,int color) {
        if(path.equals("-")){
            box(g,x-18,19,37,21,color);
            g.drawCenteredString(font,name,x,25,color);
        }else{
            box(g,x-11,18,23,23,color);
            g.renderItem(icon.apply(path),x-8,21);
            g.drawCenteredString(font,name,x,6,WHITE);
        }
    }

    static void draw(GuiGraphics g,Font font,Function<String,ItemStack> icon,Scene s,int index,long time,boolean servo) {
        g.pose().pushPose();
        g.pose().translate(7,37,0);
        box(g,0,0,150,71,LINE);
        int phase=(int)(time/85%12);
        int color=GREEN;
        switch(s.mode){
            case COIL -> {
                int count=index==0?0:index==1?18:45;
                for(int i=0;i<45;i++){
                    int x=34+i%9*9,y=5+i/9*9;
                    g.fill(x,y,x+8,y+8,i<count?GREEN:LINE);
                    if(i<count)g.fill(x+2,y+2,x+6,y+6,INK);
                }
                g.drawString(font,count+"/45",117,23,WHITE,false);
            }
            case FOLD -> {
                g.fill(9,39,46,45,LINE);
                g.fill(96,39,141,45,LINE);
                int end=index==0?117:75;
                g.renderItem(icon.apply("meka_omega_boots"),19,23);
                for(int x=35;x<end;x+=4)g.fill(x,29-(x-35)*10/(end-35),x+2,31-(x-35)*10/(end-35),BLUE);
                int y=index==0?38:23;
                for(int i=20;i<y;i+=3)g.fill(end,i,end+1,i+2,GREEN);
                g.fill(end-8,y,end+9,y+2,GREEN);
                if(index==1)g.renderItem(icon.apply("meka_omega_bodyarmor"),104,8);
            }
            case AIM -> {
                for(int i=-14;i<=14;i++){
                    int h=ARC[Math.abs(i)];
                    g.fill(75+i,26-h,76+i,27-h,LINE);
                    g.fill(75+i,26+h,76+i,27+h,LINE);
                    g.fill(75-h,26+i,76-h,27+i,LINE);
                    g.fill(75+h,26+i,76+h,27+i,LINE);
                }
                g.fill(71,26,80,27,WHITE);
                g.fill(75,22,76,31,WHITE);
                int x=servo&&index==0?116:85;
                if(index==0)color=GOLD;
                for(int i=-5;i<=5;i++){
                    int h=5-Math.abs(i);
                    g.fill(x+i,20-h,x+i+1,21+h,color);
                    if((index==0||servo)&&h>0)g.fill(x+i,21-h,x+i+1,20+h,INK);
                }
                if(index==2||servo&&index==1)g.fill(76,25,86,26,GREEN);
            }
            case SPLIT -> {
                if(index==1)color=RED;
                g.drawCenteredString(font,s.text[1],23,22,BLUE);
                g.fill(40,26,75,28,color);
                g.fill(74,13,76,41,color);
                for(int i=0;i<2;i++){
                    int y=13+27*i;
                    g.fill(76,y,99,y+2,color);
                    if(index!=1)g.fill(76+phase*2,y-1,79+phase*2,y+3,WHITE);
                    box(g,100,y-10,42,21,i==1 && index!=0 ? index==1?RED:GOLD : LINE);
                    if(index==2 && i==1)g.fill(142,y-1,148,y+1,GOLD);
                    g.drawCenteredString(font,s.text[2+i],121,y-4,index==1&&i==1?RED:WHITE);
                }
            }
            default -> {
                boolean stop=s.mode==Mode.STOP;
                if(stop)color=RED;
                int left=s.mode==Mode.PORTS?GOLD:BLUE;
                int middle=s.mode==Mode.PORTS||s.mode==Mode.START?BLUE:s.mode==Mode.OUTPUT?GREEN:GOLD;
                if(s.mode==Mode.FLOW||s.mode==Mode.START||s.mode==Mode.OUTPUT||stop)link(g,42,phase,left);
                else g.drawCenteredString(font,"+",49,25,GOLD);
                if(stop)g.drawCenteredString(font,"X",101,25,RED);
                else if(s.mode==Mode.SET)g.drawCenteredString(font,"+",101,25,GOLD);
                else link(g,94,phase,color);
                node(g,font,icon,23,s.text[1],s.left,left);
                node(g,font,icon,75,s.text[2],s.middle,middle);
                node(g,font,icon,127,s.text[3],s.right,s.mode==Mode.PORTS?RED:color);
            }
        }
        g.drawCenteredString(font,s.text[4],75,55,color);
        g.pose().popPose();
    }
}
