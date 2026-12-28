package dev.likeazusa2.mekanismarmory.client.codex;

import dev.likeazusa2.mekanismarmory.common.recipe.ArmoryIndustryRecipe;
import dev.likeazusa2.mekanismarmory.common.machine.ArmoryIndustryMachine;
import java.util.*;
import mekanism.api.recipes.basic.BasicMetallurgicInfuserRecipe;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.*;
import net.minecraft.world.level.Level;

/** Build an output index lazily for the current terminal session only. */
final class CodexRecipes {
    record Diagram(String method,List<ItemStack[]> slots,ItemStack output,String info) {}
    private final Map<Item,Recipe<?>> byOutput=new HashMap<>();
    private final Map<Item,Diagram> diagrams=new HashMap<>();
    private RecipeManager manager;

    Diagram lookup(ItemStack output,Level level) {
        var current=level.getRecipeManager();
        if(manager!=current){
            manager=current;
            byOutput.clear();
            diagrams.clear();
            for(var holder:manager.getRecipes()){
                var recipe=holder.value();
                if(!(recipe instanceof CraftingRecipe || recipe instanceof BasicMetallurgicInfuserRecipe ||
                      recipe instanceof ArmoryIndustryRecipe || recipe instanceof mekanism.api.recipes.basic.BasicEnrichingRecipe))continue;
                var result=recipe.getResultItem(level.registryAccess());
                if(!result.isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(result.getItem()).getNamespace().equals("mekanismarmory"))
                    byOutput.putIfAbsent(result.getItem(),recipe);
            }
        }
        var recipe=byOutput.get(output.getItem());
        if(recipe==null)return null;
        return diagrams.computeIfAbsent(output.getItem(),k->describe(recipe,level));
    }

    private Diagram describe(Recipe<?> recipe,Level level){
        var slots=new ArrayList<ItemStack[]>();
        String label=I18n.get("codex.mekanismarmory.ui.craft"),info="";
        if(recipe instanceof BasicMetallurgicInfuserRecipe r){
            label=I18n.get("codex.mekanismarmory.ui.infuse");
            slots.add(r.getItemInput().getRepresentations().toArray(ItemStack[]::new));
            var medium=r.getChemicalInput().getRepresentations();
            if(!medium.isEmpty())info=medium.getFirst().getTextComponent().getString()+" × "+r.getChemicalInput().amount();
        }else if(recipe instanceof mekanism.api.recipes.basic.BasicEnrichingRecipe r){
            label=I18n.get("block.mekanism.enrichment_chamber");
            slots.add(r.getInput().getRepresentations().toArray(ItemStack[]::new));
        }else if(recipe instanceof ArmoryIndustryRecipe r){
            label=I18n.get("block.mekanismarmory."+(r.machine()==ArmoryIndustryMachine.PRECISION?"precision_processor":"ammunition_assembler"));
            for(var input:r.inputs())slots.add(Arrays.stream(input.getItems()).map(s->s.copyWithCount(input.count())).toArray(ItemStack[]::new));
            info=r.ticks()+" t";
        }else{
            int width=recipe instanceof ShapedRecipe shaped?shaped.getWidth():3;
            int i=0;
            for(var part:recipe.getIngredients()){
                slots.add(part.getItems());
                if(++i%width==0)for(int j=width;j<3;j++)slots.add(new ItemStack[0]);
            }
        }
        return new Diagram(label,slots,recipe.getResultItem(level.registryAccess()),info);
    }
}
