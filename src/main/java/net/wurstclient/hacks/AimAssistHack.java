/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.Comparator;
import java.util.stream.Stream;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.Category;
import net.wurstclient.events.MouseUpdateListener;
import net.wurstclient.events.PreMotionListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.settings.AimAtSetting;
import net.wurstclient.settings.AimAtSetting.AimAt;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.FovSliderSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.settings.filterlists.EntityFilterList;
import net.wurstclient.settings.filters.*;
import net.wurstclient.util.BlockUtils;
import net.wurstclient.util.EntityUtils;
import net.wurstclient.util.MouseAimController;
import net.wurstclient.util.text.WText;

public final class AimAssistHack extends Hack
	implements UpdateListener, PreMotionListener, MouseUpdateListener
{
	private final SliderSetting range =
		new SliderSetting("Range", 4.5, 1, 6, 0.05, ValueDisplay.DECIMAL);
	
	private final SliderSetting rotationSpeed =
		new SliderSetting("Rotation Speed", 300, 10, 3600, 10,
			ValueDisplay.DEGREES.withSuffix("/s"));
	
	private final FovSliderSetting fov = new FovSliderSetting(this, 120);
	
	private final AimAtSetting aimAt =
		new AimAtSetting(AimAtSetting.genericDescription(this), AimAt.CENTER);
	
	private final SliderSetting ignoreMouseInput =
		new SliderSetting("Ignore mouse input",
			WText.translated(
				"description.wurst.setting.generic.ignore_mouse_input",
				getName()),
			0, 0, 1, 0.01, ValueDisplay.PERCENTAGE);
	
	private final CheckboxSetting checkLOS =
		new CheckboxSetting("Check line of sight",
			"description.wurst.setting.aimassist.check_line_of_sight", true);
	
	private final CheckboxSetting aimWhileBlocking =
		new CheckboxSetting("Aim while blocking",
			"description.wurst.setting.aimassist.aim_while_blocking", true);
	
	private final CheckboxSetting targetLock = new CheckboxSetting(
		"Target Look",
		"Locks onto the nearest target and doesn't switch until it dies,"
			+ " goes out of range (4 blocks), or you toggle AimAssist off/on.",
		false);
	
	private final EntityFilterList entityFilters =
		new EntityFilterList(FilterPlayersSetting.genericCombat(false),
			FilterCreativeSetting.genericCombat(true),
			FilterSleepingSetting.genericCombat(false),
			FilterFlyingSetting.genericCombat(0),
			FilterHostileSetting.genericCombat(false),
			FilterNeutralSetting
				.genericCombat(AttackDetectingEntityFilter.Mode.OFF),
			FilterPassiveSetting.genericCombat(true),
			FilterPassiveWaterSetting.genericCombat(true),
			FilterBabiesSetting.genericCombat(true),
			FilterBatsSetting.genericCombat(true),
			FilterSlimesSetting.genericCombat(true),
			FilterPetsSetting.genericCombat(true),
			FilterVillagersSetting.genericCombat(true),
			FilterZombieVillagersSetting.genericCombat(true),
			FilterGolemsSetting.genericCombat(false),
			FilterPiglinsSetting
				.genericCombat(AttackDetectingEntityFilter.Mode.OFF),
			FilterZombiePiglinsSetting
				.genericCombat(AttackDetectingEntityFilter.Mode.OFF),
			FilterEndermenSetting
				.genericCombat(AttackDetectingEntityFilter.Mode.OFF),
			FilterShulkersSetting.genericCombat(false),
			FilterInvisibleSetting.genericCombat(true),
			FilterNamedSetting.genericCombat(false),
			FilterProjectilesSetting.genericCombat(false),
			FilterArmorStandsSetting.genericCombat(true),
			FilterCrystalsSetting.genericCombat(true),
			FilterInteractionsSetting.genericCombat(true));
	
	private final MouseAimController mouseAim = new MouseAimController();
	private Entity target;
	private Entity lockedTarget;
	
	public AimAssistHack()
	{
		super("AimAssist");
		setCategory(Category.COMBAT);
		
		addSetting(range);
		addSetting(rotationSpeed);
		addSetting(fov);
		addSetting(aimAt);
		addSetting(ignoreMouseInput);
		addSetting(checkLOS);
		addSetting(aimWhileBlocking);
		addSetting(targetLock);
		
		entityFilters.forEach(this::addSetting);
	}
	
	@Override
	protected void onEnable()
	{
		WURST.getHax().autoFishHack.setEnabled(false);
		WURST.getHax().clickAuraHack.setEnabled(false);
		WURST.getHax().crystalAuraHack.setEnabled(false);
		WURST.getHax().fightBotHack.setEnabled(false);
		WURST.getHax().killauraHack.setEnabled(false);
		WURST.getHax().killauraLegitHack.setEnabled(false);
		WURST.getHax().multiAuraHack.setEnabled(false);
		WURST.getHax().protectHack.setEnabled(false);
		WURST.getHax().tpAuraHack.setEnabled(false);
		
		lockedTarget = null;
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PreMotionListener.class, this);
		EVENTS.add(MouseUpdateListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(MouseUpdateListener.class, this);
		target = null;
		lockedTarget = null;
		mouseAim.reset();
	}
	
	@Override
	public void onUpdate()
	{
		target = null;
		
		if(MC.gui.screen() instanceof AbstractContainerScreen)
			return;
		
		if(!aimWhileBlocking.isChecked() && MC.player.isUsingItem())
			return;
		
		chooseTarget();
		if(target == null)
			return;
		
		WURST.getHax().autoSwordHack.setSlot(target);
	}
	
	private void chooseTarget()
	{
		double rangeSq = range.getValueSq();
		Stream<Entity> stream = EntityUtils.getMeleeAttackableEntities()
			.filter(e -> EntityUtils.distanceToHitboxSq(e) <= rangeSq)
			.filter(fov.asEntityPredicate(this::getHorizontalAimPoint))
			.filter(e -> !checkLOS.isChecked()
				|| BlockUtils.hasLineOfSight(getHorizontalAimPoint(e)));
		
		stream = entityFilters.applyTo(stream);
		
		// Target Look — исправлено: создаём новый поток для проверки
		if(targetLock.isChecked() && lockedTarget != null)
		{
			boolean stillValid = lockedTarget.isAlive()
				&& lockedTarget.level() == MC.level
				&& MC.player.distanceTo(lockedTarget) <= 4.0F;
			
			if(stillValid)
			{
				// Создаём новый поток для проверки, чтобы не потреблять основной
				Stream<Entity> checkStream = EntityUtils
					.getMeleeAttackableEntities()
					.filter(e -> EntityUtils.distanceToHitboxSq(e) <= rangeSq)
					.filter(fov.asEntityPredicate(this::getHorizontalAimPoint))
					.filter(e -> !checkLOS.isChecked()
						|| BlockUtils.hasLineOfSight(
							getHorizontalAimPoint(e)));
				checkStream = entityFilters.applyTo(checkStream);
				
				if(checkStream.anyMatch(e -> e == lockedTarget))
				{
					target = lockedTarget;
					return;
				}
			}
			
			lockedTarget = null;
		}
		
		target = stream.min(Comparator.comparingDouble(e -> {
			float aimYaw = getHorizontalAimYaw(e);
			return Math.abs(Mth.wrapDegrees(aimYaw - MC.player.getYRot()));
		})).orElse(null);
		
		if(targetLock.isChecked() && target != null)
			lockedTarget = target;
	}
	
	private Vec3 getHorizontalAimPoint(Entity entity)
	{
		float targetYaw = getHorizontalAimYaw(entity);
		float currentPitch = MC.player.getXRot();
		
		Vec3 eye = MC.player.getEyePosition();
		AABB box = entity.getBoundingBox();
		double centerX = (box.minX + box.maxX) * 0.5;
		double centerY = (box.minY + box.maxY) * 0.5;
		double centerZ = (box.minZ + box.maxZ) * 0.5;
		double dist = eye.distanceTo(new Vec3(centerX, centerY, centerZ));
		
		double yawRad = Math.toRadians(targetYaw);
		double pitchRad = Math.toRadians(currentPitch);
		double cosPitch = Math.cos(pitchRad);
		
		Vec3 dir = new Vec3(-Math.sin(yawRad) * cosPitch,
			-Math.sin(pitchRad), Math.cos(yawRad) * cosPitch);
		
		return eye.add(dir.scale(Math.max(dist, 0.01)));
	}
	
	private float getHorizontalAimYaw(Entity entity)
	{
		Vec3 eye = MC.player.getEyePosition();
		AABB box = entity.getBoundingBox();
		
		double centerX = (box.minX + box.maxX) * 0.5;
		double centerZ = (box.minZ + box.maxZ) * 0.5;
		
		double dx = centerX - eye.x;
		double dz = centerZ - eye.z;
		float centerYaw = (float)Math.toDegrees(Math.atan2(-dx, dz));
		
		double[][] corners = {
			{box.minX, box.minZ},
			{box.minX, box.maxZ},
			{box.maxX, box.minZ},
			{box.maxX, box.maxZ}
		};
		
		float minDelta = Float.MAX_VALUE;
		float maxDelta = -Float.MAX_VALUE;
		
		for(double[] c : corners)
		{
			double cx = c[0] - eye.x;
			double cz = c[1] - eye.z;
			float cornerYaw = (float)Math.toDegrees(Math.atan2(-cx, cz));
			float delta = Mth.wrapDegrees(cornerYaw - centerYaw);
			if(delta < minDelta)
				minDelta = delta;
			if(delta > maxDelta)
				maxDelta = delta;
		}
		
		float relCurrent = Mth.wrapDegrees(MC.player.getYRot() - centerYaw);
		float closestRel = Mth.clamp(relCurrent, minDelta, maxDelta);
		float blendedRel = closestRel * 0.5F;
		
		return centerYaw + blendedRel;
	}
	
	@Override
	public void onPreMotion()
	{
		if(target == null)
		{
			mouseAim.reset();
			return;
		}
		
		mouseAim.tick(getHorizontalAimPoint(target),
			rotationSpeed.getValueI());
	}
	
	@Override
	public void onMouseUpdate(MouseUpdateEvent event)
	{
		if(target != null)
			mouseAim.applyTo(event, ignoreMouseInput.getValue());
	}
}
