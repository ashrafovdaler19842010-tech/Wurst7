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
	private boolean pendingRestoreSprint;
	private boolean pendingRestoreAutoSprint;
	private Entity pendingTarget;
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
		pendingRestoreSprint = false;
		pendingRestoreAutoSprint = false;
		pendingTarget = null;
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
		
		restorePendingState();
		pendingTarget = null;
		
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(HandleInputListener.class, this);
	}
	
	@Override
	public void onPreMotion()
	{
		if(simulatingMouseClick)
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(false);
			simulatingMouseClick = false;
		}
		
		if(pendingTarget == null)
			return;
		
		doPendingAttack();
	}
	
	@Override
	public void onHandleInput()
	{
		if(wReleasedByBot)
		{
			IKeyMapping.get(MC.options.keyUp).simulatePress(true);
			wReleasedByBot = false;
		}
		
		if(pendingTarget != null)
			return;
		
		long now = System.nanoTime();
		if(now < nextAttackTime)
			return;
		
		if(MC.gui.screen() instanceof AbstractContainerScreen)
			return;
		
		LocalPlayer player = MC.player;
		if(!attackWhileBlocking.isChecked() && player.isUsingItem())
			return;
		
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
		
		boolean inWaterOrLava =
			player.isInWater() || player.isUnderWater() || player.isInLava();
		
		if(!inWaterOrLava)
		{
			if(player.onGround() || player.isFallFlying()
				|| player.fallDistance <= 0.0F)
				return;
		}
		
		if(!inWaterOrLava && player.isSprinting())
		{
			pendingTarget = target;
			pendingRestoreSprint = true;
			player.setSprinting(false);
			
			pendingRestoreAutoSprint =
				WURST.getHax().autoSprintHack.isEnabled();
			if(pendingRestoreAutoSprint)
				WURST.getHax().autoSprintHack.setEnabled(false);
			
			if(MC.options.keyUp.isDown())
			{
				IKeyMapping.get(MC.options.keyUp).simulatePress(false);
				wReleasedByBot = true;
			}
			return;
		}
		
		performAttack(player, target);
	}
	
	private void doPendingAttack()
	{
		Entity target = pendingTarget;
		pendingTarget = null;
		
		LocalPlayer player = MC.player;
		
		boolean valid = player != null && target != null && target.isAlive()
			&& MC.hitResult instanceof EntityHitResult hit
			&& hit.getEntity() == target;
		
		if(valid)
		{
			Vec3 hitPoint = hit.getLocation();
			valid = rangeMode.getDistanceSq(target, hitPoint) <= range
				.getValueSq();
		}
		
		if(valid)
		{
			boolean inWaterOrLava = player.isInWater()
				|| player.isUnderWater() || player.isInLava();
			if(!inWaterOrLava && (player.onGround() || player.isFallFlying()
				|| player.fallDistance <= 0.0F))
				valid = false;
		}
		
		try
		{
			if(valid)
				performAttack(player, target);
			
		}finally
		{
			restorePendingState();
		}
	}
	
	private void performAttack(LocalPlayer player, Entity target)
	{
		WURST.getHax().autoSwordHack.setSlot(target);
		
		boolean wasWPressed = MC.options.keyUp.isDown();
		if(wasWPressed && !wReleasedByBot)
		{
			IKeyMapping.get(MC.options.keyUp).simulatePress(false);
			wReleasedByBot = true;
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
		}
		
		double cpsMin = Math.min(speedMin.getValue(), speedMax.getValue());
		double cpsMax = Math.max(speedMin.getValue(), speedMax.getValue());
		double chosenCps = cpsMin + random.nextDouble() * (cpsMax - cpsMin);
		long delayNs = (long)(1_000_000_000.0 / chosenCps);
		nextAttackTime = System.nanoTime() + delayNs;
	}
	
	private void restorePendingState()
	{
		if(pendingRestoreSprint && MC.player != null)
		{
			MC.player.setSprinting(true);
			pendingRestoreSprint = false;
		}
		
		if(pendingRestoreAutoSprint)
		{
			WURST.getHax().autoSprintHack.setEnabled(true);
			pendingRestoreAutoSprint = false;
		}
	}
}
