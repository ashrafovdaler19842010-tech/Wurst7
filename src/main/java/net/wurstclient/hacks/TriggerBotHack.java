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
import net.wurstclient.events.MovementInputEvent;
import net.wurstclient.events.MovementInputListener;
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
	implements HandleInputListener, MovementInputListener, PreMotionListener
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
	
	private Entity pendingTarget;
	private boolean pendingCrit;
	private boolean pendingSprintReset;
	private long nextAttackTime = 0L;
	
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
		
		nextAttackTime = 0L;
		pendingTarget = null;
		pendingCrit = false;
		pendingSprintReset = false;
		EVENTS.add(HandleInputListener.class, this);
		EVENTS.add(MovementInputListener.class, this);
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
		
		pendingTarget = null;
		pendingCrit = false;
		pendingSprintReset = false;
		
		EVENTS.remove(HandleInputListener.class, this);
		EVENTS.remove(MovementInputListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
	}
	
	@Override
	public void onHandleInput()
	{
		if(simulatingMouseClick)
		{
			IKeyMapping.get(MC.options.keyAttack).simulatePress(false);
			simulatingMouseClick = false;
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
		
		// Защита от чужих ударов / бессмертия цели
		if(target.hurtTime > 0 || target.invulnerableTime > 0)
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
		
		boolean canCrit = !inWaterOrLava && isCritPossible(player);
		double charge = player.getAttackStrengthScale(0.5F);
		
		if(canCrit)
		{
			double min = Math.min(cooldownMin.getValue(),
				cooldownMax.getValue());
			double max = Math.max(cooldownMin.getValue(),
				cooldownMax.getValue());
			
			if(charge < min || charge > max)
				return;
			
		}else if(inWaterOrLava)
		{
			// В воде просто бьём по готовности удара
			if(charge < 0.9)
				return;
			
		}else
		{
			// Не в фазе падения — обычный удар по готовности
			if(charge < 0.9)
				return;
		}
		
		if(canCrit && player.isSprinting())
		{
			pendingTarget = target;
			pendingCrit = true;
			pendingSprintReset = true;
			return;
		}
		
		performAttack(player, target, canCrit);
	}
	
	@Override
	public void onMovementInput(MovementInputEvent event)
	{
		if(!pendingSprintReset)
			return;
		
		event.forward = 0.0F;
		pendingSprintReset = false;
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
		
		Entity target = pendingTarget;
		pendingTarget = null;
		
		LocalPlayer player = MC.player;
		if(player == null || target == null || !target.isAlive())
			return;
		
		if(MC.hitResult instanceof EntityHitResult hit
			&& hit.getEntity() == target)
			performAttack(player, target, pendingCrit);
		
		pendingCrit = false;
	}
	
	private boolean isCritPossible(LocalPlayer player)
	{
		return player.fallDistance > 0.0F && !player.onGround()
			&& !player.isFallFlying() && !player.onClimbable()
			&& !player.hasEffect(MobEffects.BLINDNESS)
			&& !player.hasEffect(MobEffects.SLOW_FALLING);
	}
	
	private void performAttack(LocalPlayer player, Entity target,
		boolean crit)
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
		
		double cpsMin = Math.min(cooldownMin.getValue(),
			cooldownMax.getValue());
		double cpsMax = Math.max(cooldownMin.getValue(),
			cooldownMax.getValue());
		double chosen = cpsMin + random.nextDouble() * (cpsMax - cpsMin);
		long delayNs = (long)(1_000_000_000.0 / chosen);
		nextAttackTime = System.nanoTime() + delayNs;
	}
}
