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
import net.minecraft.world.effect.MobEffects;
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
	"auto clicker", "smart crit"})
public final class TriggerBotHack extends Hack
	implements HandleInputListener, PreMotionListener
{
	private final SliderSetting range =
		new SliderSetting("Range", 4.25, 1, 6, 0.05, ValueDisplay.DECIMAL);
	
	private final AttackRangeModeSetting rangeMode =
		new AttackRangeModeSetting();
	
	private final SliderSetting cooldownMin = new SliderSetting(
		"Cooldown Min", 0.89, 0.75, 1.0, 0.01, ValueDisplay.DECIMAL);
	
	private final SliderSetting cooldownMax = new SliderSetting(
		"Cooldown Max", 0.93, 0.75, 1.0, 0.01, ValueDisplay.DECIMAL);
	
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
	private double nextThreshold;
	
	private Entity pendingTarget;
	private boolean pendingRestoreW;
	private boolean pendingRestoreAutoSprint;
	private int pendingTicks;
	
	private boolean prevOnGround;
	private long lastJumpTime;
	private boolean hasAttackedInJump;
	
	public TriggerBotHack()
	{
		super("TriggerBot");
		setCategory(Category.COMBAT);
		
		addSetting(range);
		addSetting(rangeMode);
		addSetting(cooldownMin);
		addSetting(cooldownMax);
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
		
		nextThreshold = randomThreshold();
		pendingTarget = null;
		pendingRestoreW = false;
		pendingRestoreAutoSprint = false;
		pendingTicks = 0;
		prevOnGround = true;
		lastJumpTime = 0L;
		hasAttackedInJump = false;
		EVENTS.add(HandleInputListener.class, this);
		EVENTS.add(PreMotionListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		if(simulatingMouseClick)
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(false);
			simulatingMouseClick = false;
		}
		
		if(pendingTarget != null || pendingRestoreW
			|| pendingRestoreAutoSprint)
			restorePendingState();
		
		EVENTS.remove(HandleInputListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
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
		if(simulatingMouseClick)
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(false);
			simulatingMouseClick = false;
		}
		
		LocalPlayer player = MC.player;
		if(player == null)
			return;
		
		long now = System.currentTimeMillis();
		
		// Ожидание сброса спринта перед критом (максимум 1 тик ожидания)
		if(pendingTarget != null)
		{
			player.zza = 0.0F;
			if(pendingRestoreW && MC.options.keyUp.isDown())
				IKeyMapping.get(MC.options.keyUp).simulatePress(false);
			
			if(player.isSprinting() && pendingTicks < 1)
			{
				pendingTicks++;
				return;
			}
			
			if(MC.gui.screen() instanceof AbstractContainerScreen)
			{
				restorePendingState();
				return;
			}
			
			Entity target = pendingTarget;
			if(target == null || !target.isAlive())
			{
				restorePendingState();
				return;
			}
			
			if(!(MC.hitResult instanceof EntityHitResult hit)
				|| hit.getEntity() != target)
			{
				restorePendingState();
				return;
			}
			
			Vec3 hitPoint = waitForRotPacket.isChecked()
				? RotationUtils.raycastBox(
					RotationUtils.getLastReportedRotation(),
					target.getBoundingBox())
				: hit.getLocation();
			if(hitPoint == null || rangeMode.getDistanceSq(target,
				hitPoint) > range.getValueSq())
			{
				restorePendingState();
				return;
			}
			
			performAttack(player, target);
			hasAttackedInJump = true;
			restorePendingState();
			return;
		}
		
		if(MC.gui.screen() instanceof AbstractContainerScreen)
			return;
		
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
		
		boolean inWater = player.isInWater() || player.isUnderWater()
			|| player.isInLava();
		
		boolean onGround = player.onGround();
		boolean falling = !onGround && player.fallDistance > 0.0F
			&& !player.isFallFlying() && !player.onClimbable()
			&& !player.hasEffect(MobEffects.BLINDNESS)
			&& !player.hasEffect(MobEffects.SLOW_FALLING);
		
		// Отслеживание прыжка
		if(prevOnGround && !onGround)
		{
			lastJumpTime = now;
			hasAttackedInJump = false;
		}
		if(onGround)
			hasAttackedInJump = false;
		prevOnGround = onGround;
		
		double charge = player.getAttackStrengthScale(0.5F);
		
		if(inWater)
		{
			if(charge < 0.9)
				return;
			performAttack(player, target);
			return;
		}
		
		if(!onGround)
		{
			if(falling && !hasAttackedInJump)
			{
				double required = Math.max(nextThreshold, 0.901F);
				
				if(charge < required)
					return;
				
				if(player.isSprinting())
				{
					pendingTarget = target;
					pendingTicks = 0;
					
					pendingRestoreAutoSprint =
						WURST.getHax().autoSprintHack.isEnabled();
					if(pendingRestoreAutoSprint)
						WURST.getHax().autoSprintHack.setEnabled(false);
					
					pendingRestoreW = MC.options.keyUp.isDown();
					if(pendingRestoreW)
						IKeyMapping.get(MC.options.keyUp)
							.simulatePress(false);
					
					player.zza = 0.0F;
					return;
				}
				
				performAttack(player, target);
				hasAttackedInJump = true;
				return;
			}
			return;
		}
		
		// На земле
		if(now - lastJumpTime > 700L)
		{
			if(charge < 0.9)
				return;
			performAttack(player, target);
		}
	}
	
	private double randomThreshold()
	{
		double min = Math.min(cooldownMin.getValue(), cooldownMax.getValue());
		double max = Math.max(cooldownMin.getValue(), cooldownMax.getValue());
		return min + random.nextDouble() * (max - min);
	}
	
	private void performAttack(LocalPlayer player, Entity target)
	{
		WURST.getHax().autoSwordHack.setSlot(target);
		
		if(simulateMouseClick.isChecked())
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(true);
			simulatingMouseClick = true;
			
		}else
		{
			MC.gameMode.attack(player, target);
			attackSwing.swing();
		}
		
		nextThreshold = randomThreshold();
	}
	
	private void restorePendingState()
	{
		if(pendingRestoreW)
		{
			IKeyMapping.get(MC.options.keyUp).simulatePress(true);
			pendingRestoreW = false;
		}
		
		if(pendingRestoreAutoSprint)
		{
			WURST.getHax().autoSprintHack.setEnabled(true);
			pendingRestoreAutoSprint = false;
		}
		
		pendingTarget = null;
		pendingTicks = 0;
	}
}
