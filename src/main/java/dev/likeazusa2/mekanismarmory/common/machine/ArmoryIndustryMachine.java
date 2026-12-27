package dev.likeazusa2.mekanismarmory.common.machine;

import net.minecraft.resources.ResourceLocation;

public enum ArmoryIndustryMachine {
    PRECISION(1, 1, 200, 80_000, "precision/small_casing"),
    ASSEMBLER(6, 2, 400, 160_000, "assembly/round_normal");

    public final int inputs;
    public final int outputs;
    public final long energyPerTick;
    public final long capacity;
    public final ResourceLocation defaultProgram;

    ArmoryIndustryMachine(int inputs, int outputs, long energyPerTick, long capacity, String defaultProgram) {
        this.inputs = inputs;
        this.outputs = outputs;
        this.energyPerTick = energyPerTick;
        this.capacity = capacity;
        this.defaultProgram = ResourceLocation.fromNamespaceAndPath("mekanismarmory", "industry/" + defaultProgram);
    }
}
