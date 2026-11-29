package dev.bazaaredge.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractSignEditScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only access to what you've typed on a sign, to check it against what the plan says to type. */
@Mixin(AbstractSignEditScreen.class)
public interface SignEditScreenAccessor {
    @Accessor("messages") String[] bazaaredge$messages();
    @Accessor("line") int bazaaredge$line();
}
