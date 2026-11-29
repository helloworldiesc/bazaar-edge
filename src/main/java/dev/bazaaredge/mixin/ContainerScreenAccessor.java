package dev.bazaaredge.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only access to where the container is drawn, so highlights line up with the slots. */
@Mixin(AbstractContainerScreen.class)
public interface ContainerScreenAccessor {
    @Accessor("leftPos") int bazaaredge$leftPos();
    @Accessor("topPos") int bazaaredge$topPos();
    @Accessor("imageWidth") int bazaaredge$imageWidth();
    @Accessor("imageHeight") int bazaaredge$imageHeight();
}
