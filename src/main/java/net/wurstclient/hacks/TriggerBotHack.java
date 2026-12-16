/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.Random;
import java.util.concurrent.locks.LockSupport;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.MaceItem;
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
	
	private final CheckboxSetting onlySword = new CheckboxSetting(
		"Only Sword / Mace",
		"Attacks only while holding a sword or a mace.\n\n"
			+ "Useful if you don't want to accidentally hit with other items.",
		false);
	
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
	
	private final Random random = new Random();
	private boolean simulatingMouseClick;
	private boolean wReleasedByBot;
	private boolean wasSprinting;
	private boolean autoSprintWasEnabled;
	private long nextAttackTime = 0L;
	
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
		addSetting(onlySword);
		addSetting(attackWhileBlocking);
		addSetting(simulateMouseClick);
		
		entityFilters.forEach(this::addSetting);
	}
	
	@Override
	protected void onEnable()
	{
		WURST.getHax().clickAuraHack.setEnabled(false);
		WURST.getHax().crystalAuraHack.setEnabled(false);
		WURST.getHax().fightBotHack.setEnabled(false);
		WURST.getHax().killauraLegitHack.setEnabled(false);
		WURST.getHax().killauraHack.setEnabled(false);
		WURST.getHax().multiAuraHack.setEnabled(false);
		WURST.getHax().protectHack.setEnabled(false);
		WURST.getHax().tpAuraHack.setEnabled(false);
		
		nextAttackTime = 0L;
		wReleasedByBot = false;
		wasSprinting = false;
		autoSprintWasEnabled = false;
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
		
		if(wReleasedByBot)
		{
			IKeyMapping.get(MC.options.keyUp).simulatePress(true);
			wReleasedByBot = false;
		}
		
		if(wasSprinting && MC.player != null)
		{
			MC.player.setSprinting(true);
			wasSprinting = false;
		}
		
		if(autoSprintWasEnabled)
		{
			WURST.getHax().autoSprintHack.setEnabled(true);
			autoSprintWasEnabled = false;
		}
		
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
		if(wReleasedByBot)
		{
			IKeyMapping.get(MC.options.keyUp).simulatePress(true);
			wReleasedByBot = false;
		}
		
		long now = System.nanoTime();
		if(now < nextAttackTime)
			return;
		
		if(MC.gui.screen() instanceof AbstractContainerScreen)
			return;
		
		LocalPlayer player = MC.player;
		if(!attackWhileBlocking.isChecked() && player.isUsingItem())
			return;
		
		// Only Sword / Mace — проверка через тег мечей и класс булавы
		if(onlySword.isChecked()
			&& !player.getMainHandItem().is(ItemTags.SWORDS)
			&& !(player.getMainHandItem().getItem() instanceof MaceItem))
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
		
		// В воде/лаве криты невозможны — бьём просто по кулдауну.
		// На суше — только в падении (криты).
		boolean inWaterOrLava =
			player.isInWater() || player.isUnderWater() || player.isInLava();
		
		if(!inWaterOrLava)
		{
			if(player.onGround() || player.isFallFlying()
				|| player.fallDistance <= 0.0F)
				return;
		}
		
		WURST.getHax().autoSwordHack.setSlot(target);
		
		// Временно отключаем AutoSprint, если он включён, чтобы не мешал
		autoSprintWasEnabled = WURST.getHax().autoSprintHack.isEnabled();
		if(autoSprintWasEnabled)
			WURST.getHax().autoSprintHack.setEnabled(false);
		
		// Сброс спринта для 100% крита (с задержкой 4-9 мс и рандомом)
		wasSprinting = player.isSprinting();
		if(wasSprinting)
		{
			player.setSprinting(false);
			LockSupport.parkNanos(4_000_000L + random.nextInt(5_000_000));
			// Повторный сброс на всякий случай (если что-то успело вернуть спринт)
			player.setSprinting(false);
		}
		
		// Отпускаем W на 4-9 мс только если он реально был зажат
		boolean wasWPressed = MC.options.keyUp.isDown();
		if(wasWPressed)
		{
			IKeyMapping.get(MC.options.keyUp).simulatePress(false);
			wReleasedByBot = true;
			LockSupport.parkNanos(4_000_000L + random.nextInt(5_000_000));
		}
		
		try
		{
			if(simulateMouseClick.isChecked())
			{
				IKeyMapping.get(MC.options.keyAttack).simulatePress(true);
				simulatingMouseClick = true;
				
			}else
			{
				MC.gameMode.attack(player, target);
				attackSwing.swing();
			}
		}finally
		{
			if(wReleasedByBot)
			{
				IKeyMapping.get(MC.options.keyUp).simulatePress(true);
				wReleasedByBot = false;
			}
			
			if(wasSprinting)
			{
				player.setSprinting(true);
				wasSprinting = false;
			}
			
			if(autoSprintWasEnabled)
			{
				WURST.getHax().autoSprintHack.setEnabled(true);
				autoSprintWasEnabled = false;
			}
		}
		
		// Рандом CPS между Speed Min и Speed Max
		double cpsMin = Math.min(speedMin.getValue(), speedMax.getValue());
		double cpsMax = Math.max(speedMin.getValue(), speedMax.getValue());
		double chosenCps = cpsMin + random.nextDouble() * (cpsMax - cpsMin);
		long delayNs = (long)(1_000_000_000.0 / chosenCps);
		
		nextAttackTime = System.nanoTime() + delayNs;
	}
}
