package ekuzo.crazyworldprogression.mixin.client;

import com.llamalad7.mixinextras.sugar.Local;
import ekuzo.crazyworldprogression.client.CwpMenuScreen;
import ekuzo.crazyworldprogression.client.MenuTabs;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Adds one button directly above Save and Quit / Disconnect: the menu (journal, party, friends and clan, waypoints,
 * settings), under the name a content mod gives it ("Echelon menu"). Everything else of CWP lives in that menu.
 */
@Mixin(PauseScreen.class)
public abstract class PauseScreenSettingsMixin {
    @Inject(method = "createPauseMenu", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/network/chat/CommonComponents;disconnectButtonLabel(Z)Lnet/minecraft/network/chat/Component;"))
    private void cwp$addMenuButton(CallbackInfo callback, @Local GridLayout.RowHelper helper) {
        Screen screen = (Screen) (Object) this;
        helper.addChild(Button.builder(MenuTabs.menuTitle(),
                ignored -> Minecraft.getInstance().gui.setScreen(new CwpMenuScreen(screen))).width(204).build(), 2);
    }
}
