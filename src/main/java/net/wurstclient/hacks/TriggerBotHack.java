/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.Random;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.HandleInputListener;
import net.wurstclient.events.PreMotionListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.mixinterface.IKeyMapping;
import net.wurstclient.settings.AttackRangeModeSetting;
import net.wurstclient.settings.AttackSpeedRandomizationSetting;
import net.wurstclient.settings.AttackSwingSetting;
import net.wurstclient.settings.AttackSwingSetting.AttackSwing;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.settings.WaitForRotPacketSetting;
import net.wurstclient.settings.filterlists.EntityFilterList;
import net.wurstclient.util.EntityUtils;
import net.wurstclient.util.RotationUtils;

@SearchTags({"trigger bot", "AutoAttack", "auto attack", "AutoClicker",
	"auto clicker"})
public final class TriggerBotHack extends Hack
	implements PreMotionListener, HandleInputListener
{
	private final SliderSetting range =
		new SliderSetting("Range", 4.25, 1, 6, 0.05, ValueDisplay.DECIMAL);
	
	private final AttackRangeModeSetting rangeMode =
		new AttackRangeModeSetting();
	
	// Два слайдера скорости (CPS)
	private final SliderSetting speedMin = new SliderSetting(
		"Speed Min (CPS)", 1.8, 1.0, 20.0, 0.1, ValueDisplay.DECIMAL);
	
	private final SliderSetting speedMax = new SliderSetting(
		"Speed Max (CPS)", 1.9, 1.0, 20.0, 0.1, ValueDisplay.DECIMAL);
	
	private final AttackSpeedRandomizationSetting speedRandMS =
		new AttackSpeedRandomizationSetting();
	
	private final AttackSwingSetting attackSwing =
		new AttackSwingSetting(this, AttackSwing.CLIENT);
	
	private final WaitForRotPacketSetting waitForRotPacket =
		new WaitForRotPacketSetting();
	
	private final CheckboxSetting attackWhileBlocking =
		new CheckboxSetting("Attack while blocking",
			"Attacks even while you're blocking with a shield or using"
				+ " items.\n\n"
				+ "This would not be possible in vanilla and won't work if"
				+ " \"Simulate mouse click\" is enabled.",
			false);
	
	private final CheckboxSetting simulateMouseClick = new CheckboxSetting(
		"Simulate mouse click",
		"Simulates an actual mouse click (or key press) when attacking. Can be"
			+ " used to trick CPS measuring tools into thinking that you're"
			+ " attacking manually.\n\n"
			+ "\u00a7c\u00a7lWARNING:\u00a7r Simulating mouse clicks can lead"
			+ " to unexpected behavior, like in-game menus clicking themselves."
			+ " Also, the \"Attack swing\" and \"Attack while blocking\" settings"
			+ " will not work while this option is enabled.",
		false);
	
	private final EntityFilterList entityFilters =
		EntityFilterList.genericMeleeCombat();
	
	private boolean simulatingMouseClick;
	
	// Таймер для CPS
	private long lastAttackTime = 0L;
	private final Random random = new Random();
	
	public TriggerBotHack()
	{
		super("TriggerBot");
		setCategory(Category.COMBAT);
		
		addSetting(range);
		addSetting(rangeMode);
		addSetting(speedMin);
		addSetting(speedMax);
		addSetting(speedRandMS);
		addSetting(attackSwing);
		addSetting(waitForRotPacket);
		addSetting(attackWhileBlocking);
		addSetting(simulateMouseClick);
		
		entityFilters.forEach(this::addSetting);
	}
	
	@Override
	protected void onEnable()
	{
		// disable other killauras
		WURST.getHax().clickAuraHack.setEnabled(false);
		WURST.getHax().crystalAuraHack.setEnabled(false);
		WURST.getHax().fightBotHack.setEnabled(false);
		WURST.getHax().killauraLegitHack.setEnabled(false);
		WURST.getHax().killauraHack.setEnabled(false);
		WURST.getHax().multiAuraHack.setEnabled(false);
		WURST.getHax().protectHack.setEnabled(false);
		WURST.getHax().tpAuraHack.setEnabled(false);
		
		lastAttackTime = 0L;
		EVENTS.add(PreMotionListener.class, this);
		EVENTS.add(HandleInputListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		if(simulatingMouseClick)
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(false);
			simulatingMouseClick = false;
		}
		
		// Защита от залипания W: если он был отпущен, вернуть
		IKeyMapping keyUp = IKeyMapping.get(MC.options.keyUp);
		if(keyUp != null)
			keyUp.simulatePress(MC.options.keyUp.isDown());
		
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(HandleInputListener.class, this);
	}
	
	@Override
	public void onPreMotion()
	{
		if(!simulatingMouseClick)
			return;
		
		IKeyMapping.get(MC.options.keyAttack).simulatePress(false);
		simulatingMouseClick = false;
	}
	
	@Override
	public void onHandleInput()
	{
		long now = System.currentTimeMillis();
		
		// Расчёт случайной задержки между speedMin и speedMax (CPS)
		double minCPS = Math.min(speedMin.getValue(), speedMax.getValue());
		double maxCPS = Math.max(speedMin.getValue(), speedMax.getValue());
		double chosenCPS = minCPS + random.nextDouble() * (maxCPS - minCPS);
		long delayMs = (long)(1000.0 / chosenCPS);
		
		if(now - lastAttackTime < delayMs)
			return;
		
		// don't attack when a container/inventory screen is open
		if(MC.gui.screen() instanceof AbstractContainerScreen)
			return;
		
		LocalPlayer player = MC.player;
		if(!attackWhileBlocking.isChecked() && player.isUsingItem())
			return;
		
		if(!(MC.hitResult instanceof EntityHitResult hit))
			return;
		
		Entity target = hit.getEntity();
		if(!EntityUtils.IS_ATTACKABLE_MELEE.test(target)
			|| !entityFilters.testOne(target))
			return;
		
		Vec3 hitPoint = waitForRotPacket.isChecked()
			? RotationUtils.raycastBox(RotationUtils.getLastReportedRotation(),
				target.getBoundingBox())
			: hit.getLocation();
		if(hitPoint == null)
			return;
		
		if(rangeMode.getDistanceSq(target, hitPoint) > range.getValueSq())
			return;
		
		// === ТОЛЬКО КРИТЫ ===
		// Должен быть в падении, не на земле, не в элитрах, не в воде/лаве
		if(player.onGround() || player.isFallFlying()
			|| player.fallDistance <= 0.0F || player.isInWater()
			|| player.isInLava())
			return;
		
		WURST.getHax().autoSwordHack.setSlot(target);
		
		// === ОТПУСКАНИЕ W НА 1-3 МС ===
		IKeyMapping keyUp = IKeyMapping.get(MC.options.keyUp);
		boolean wasWPressed = keyUp != null && keyUp.isActuallyPressed();
		
		if(wasWPressed)
		{
			keyUp.simulatePress(false);
			try
			{
				Thread.sleep(1 + random.nextInt(3)); // 1-3 мс
			}catch(InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
		}
		
		if(simulateMouseClick.isChecked())
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(true);
			simulatingMouseClick = true;
			
		}else
		{
			MC.gameMode.attack(player, target);
			attackSwing.swing();
		}
		
		if(wasWPressed)
			keyUp.simulatePress(true);
		
		lastAttackTime = now;
	}
}
