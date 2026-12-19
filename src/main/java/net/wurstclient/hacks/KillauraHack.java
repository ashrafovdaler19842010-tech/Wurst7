/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.HandleInputListener;
import net.wurstclient.events.MouseUpdateListener;
import net.wurstclient.events.MouseUpdateListener.MouseUpdateEvent;
import net.wurstclient.events.PreMotionListener;
import net.wurstclient.events.RenderListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
import net.wurstclient.mixinterface.IKeyMapping;
import net.wurstclient.settings.AimAtSetting;
import net.wurstclient.settings.AimAtSetting.AimAt;
import net.wurstclient.settings.AttackPrioritySetting;
import net.wurstclient.settings.AttackPrioritySetting.AttackPriority;
import net.wurstclient.settings.AttackSwingSetting;
import net.wurstclient.settings.AttackSwingSetting.AttackSwing;
import net.wurstclient.settings.CheckboxSetting;
import net.wurstclient.settings.FovSliderSetting;
import net.wurstclient.settings.PauseAttackOnContainersSetting;
import net.wurstclient.settings.SliderSetting;
import net.wurstclient.settings.SliderSetting.ValueDisplay;
import net.wurstclient.settings.filterlists.EntityFilterList;
import net.wurstclient.util.BlockUtils;
import net.wurstclient.util.EntityUtils;
import net.wurstclient.util.MouseAimController;
import net.wurstclient.util.RenderUtils;
import net.wurstclient.util.RotationUtils;

@SearchTags({"kill aura", "ForceField", "force field", "CrystalAura",
	"crystal aura", "AutoCrystal", "auto crystal", "crit aura"})
public final class KillauraHack extends Hack implements UpdateListener,
	PreMotionListener, HandleInputListener, MouseUpdateListener, RenderListener
{
	private final SliderSetting attackRange =
		new SliderSetting("Attack Range", 3.0, 1.0, 6.0, 0.05,
			ValueDisplay.DECIMAL);
	
	private final SliderSetting aimRange = new SliderSetting("Aim Range", 6.0,
		1.0, 10.0, 0.05, ValueDisplay.DECIMAL);
	
	private final SliderSetting cooldown = new SliderSetting(
		"Attack cooldown", "Minimum attack charge. Critical hits require more than 90%.",
		0.93, 0.91, 0.93, 0.01, ValueDisplay.DECIMAL);

	private final SliderSetting turnSpeed = new SliderSetting(
		"Turn speed", 1200.0, 100.0, 2400.0, 50.0,
		ValueDisplay.DEGREES.withSuffix("/s"));

	private final CheckboxSetting smartCrits = new CheckboxSetting("Smart criticals",
		"Attack normally on the ground; wait for a falling critical when jumping.", true);

	private final AttackPrioritySetting priority =
		AttackPrioritySetting.withoutAngleDistOption(
			AttackPrioritySetting.genericDescription(), AttackPriority.ANGLE);
	
	private final FovSliderSetting fov = FovSliderSetting.genericCombat(360);
	
	private final AimAtSetting aimAt =
		new AimAtSetting(AimAtSetting.genericDescription(this), AimAt.CENTER);
	
	private final AttackSwingSetting attackSwing = new AttackSwingSetting(
		AttackSwingSetting.genericCombatDescription(this), AttackSwing.CLIENT);
	
	private final CheckboxSetting damageIndicator = new CheckboxSetting(
		"Damage indicator",
		"Renders a colored box within the target, inversely proportional to its remaining health.",
		true);
	
	private final PauseAttackOnContainersSetting pauseOnContainers =
		new PauseAttackOnContainersSetting(true);
	
	private final CheckboxSetting checkLOS =
		new CheckboxSetting("Check line of sight",
			"Ensures that you don't reach through blocks when attacking.\n\n"
				+ "Slower but can help with anti-cheat plugins.",
			false);
	
	private final CheckboxSetting onlySword = new CheckboxSetting("Only Sword",
		"Атаковать только при наличии меча в руке.", true);
	
	private final EntityFilterList entityFilters =
		EntityFilterList.genericMeleeCombat();
	
	private Entity target;
	private Entity renderTarget;
	private final MouseAimController mouseAim = new MouseAimController();
	private Entity aimedEntity;
	private Vec3 pointStart;
	private Vec3 pointEnd;
	private int pointTicks;
	private int pointDuration;
	private boolean forwardReleased;
	private Entity preparedTarget;
	private boolean preparedInAir;
	private int ticksSinceAttack = Integer.MAX_VALUE;
	
	public KillauraHack()
	{
		super("Killaura");
		setCategory(Category.COMBAT);
		
		addSetting(attackRange);
		addSetting(aimRange);
		addSetting(cooldown);
		addSetting(turnSpeed);
		addSetting(smartCrits);
		addSetting(priority);
		addSetting(fov);
		addSetting(aimAt);
		addSetting(attackSwing);
		addSetting(damageIndicator);
		addSetting(pauseOnContainers);
		addSetting(checkLOS);
		addSetting(onlySword);
		
		entityFilters.forEach(this::addSetting);
	}
	
	@Override
	protected void onEnable()
	{
		WURST.getHax().aimAssistHack.setEnabled(false);
		WURST.getHax().clickAuraHack.setEnabled(false);
		WURST.getHax().crystalAuraHack.setEnabled(false);
		WURST.getHax().criticalsHack.setEnabled(false);
		WURST.getHax().fightBotHack.setEnabled(false);
		WURST.getHax().killauraLegitHack.setEnabled(false);
		WURST.getHax().multiAuraHack.setEnabled(false);
		WURST.getHax().protectHack.setEnabled(false);
		WURST.getHax().triggerBotHack.setEnabled(false);
		WURST.getHax().tpAuraHack.setEnabled(false);
		
		mouseAim.reset();
		aimedEntity = null;
		forwardReleased = false;
		ticksSinceAttack = Integer.MAX_VALUE;
		
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PreMotionListener.class, this);
		EVENTS.add(HandleInputListener.class, this);
		EVENTS.add(MouseUpdateListener.class, this);
		EVENTS.add(RenderListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(HandleInputListener.class, this);
		EVENTS.remove(MouseUpdateListener.class, this);
		restoreForward();
		mouseAim.reset();
		aimedEntity = null;
		EVENTS.remove(RenderListener.class, this);
		
		target = null;
		renderTarget = null;
	}
	
	@Override
	public void onUpdate()
	{
		target = null;
		renderTarget = null;
		if(ticksSinceAttack < Integer.MAX_VALUE)
			ticksSinceAttack++;
		
		if(pauseOnContainers.shouldPause())
			return;
		
		LocalPlayer player = MC.player;
		if(player == null || MC.level == null || MC.gameMode == null)
			return;
		
		if(onlySword.isChecked()
			&& !player.getMainHandItem().is(ItemTags.SWORDS))
			return;
		
		double aimRangeSq = aimRange.getValueSq();
		
		Stream<Entity> stream = EntityUtils.getMeleeAttackableEntities()
			.filter(e -> EntityUtils.distanceToHitboxSq(e) <= aimRangeSq)
			.filter(fov.asEntityPredicate(aimAt::getAimPoint))
			.filter(e -> !checkLOS.isChecked()
				|| BlockUtils.hasLineOfSight(aimAt.getAimPoint(e)));
		
		stream = entityFilters.applyTo(stream);
		
		target = stream.min(priority.getComparator(aimAt::getAimPoint))
			.orElse(null);
		renderTarget = target;
		if(target == null)
			return;
		
		if(EntityUtils.distanceToHitboxSq(target) <= attackRange.getValueSq())
			WURST.getHax().autoSwordHack.setSlot(target);
	}
	
	@Override
	public void onPreMotion()
	{
		if(target == null || MC.player == null || MC.player.isPassenger())
		{
			mouseAim.reset();
			aimedEntity = null;
			return;
		}

		Vec3 point = getMovingAimPoint(target);
		// Ease the speed down near the current point without stopping the camera.
		double angle = RotationUtils.getAngleToLookVec(point);
		double t = Math.min(1, angle / 45.0);
		double ease = t * t * (3 - 2 * t);
		float speed = (float)(turnSpeed.getValue() * (0.4 + 0.6 * ease));
		mouseAim.tick(point, speed);
	}

	private Vec3 getMovingAimPoint(Entity entity)
	{
		ThreadLocalRandom random = ThreadLocalRandom.current();
		if(aimedEntity != entity)
		{
			aimedEntity = entity;
			pointStart = new Vec3(0.5, 0.5, 0.5);
			pointEnd = randomAimOffset(random);
			pointTicks = 0;
			pointDuration = random.nextInt(10, 21);
		}else if(pointTicks >= pointDuration)
		{
			pointStart = pointEnd;
			pointEnd = randomAimOffset(random);
			pointTicks = 0;
			pointDuration = random.nextInt(10, 21);
		}

		double progress = Math.min(1.0, (double)++pointTicks / pointDuration);
		double eased = progress * progress * (3 - 2 * progress);
		Vec3 offset = pointStart.lerp(pointEnd, eased);
		AABB box = entity.getBoundingBox();
		Vec3 base = aimAt.getAimPoint(entity);
		return new Vec3(clampToBox(base.x, offset.x, box.minX, box.getXsize()),
			clampToBox(base.y, offset.y, box.minY, box.getYsize()),
			clampToBox(base.z, offset.z, box.minZ, box.getZsize()));
	}

	private double clampToBox(double base, double offset, double min, double size)
	{
		return Math.max(min + size * 0.05,
			Math.min(min + size * 0.95, base + (offset - 0.5) * size));
	}

	private Vec3 randomAimOffset(ThreadLocalRandom random)
	{
		// Keep the entire trajectory inside the box, including its endpoints.
		return new Vec3(random.nextDouble(0.25, 0.75),
			random.nextDouble(0.3, 0.75), random.nextDouble(0.25, 0.75));
	}

	@Override
	public void onMouseUpdate(MouseUpdateEvent event)
	{
		if(target != null && MC.player != null && !MC.player.isPassenger())
			mouseAim.applyTo(event, 0);
	}

	@Override
	public void onHandleInput()
	{
		// Restore the physical key even if the target disappears or a GUI opens.
		boolean releasedLastTick = forwardReleased;
		Entity previousTarget = preparedTarget;
		boolean wasInAir = preparedInAir;
		restoreForward();

		LocalPlayer player = MC.player;
		if(player == null || MC.gameMode == null || target == null
			|| !target.isAlive() || player.isPassenger() || player.isUsingItem()
			|| pauseOnContainers.shouldPause())
			return;
		if(releasedLastTick && (target != previousTarget
			|| wasInAir && player.onGround()))
			return;
		if(onlySword.isChecked() && !player.getMainHandItem().is(ItemTags.SWORDS))
			return;
		if(EntityUtils.distanceToHitboxSq(target) > attackRange.getValueSq())
			return;

		// Require both the visible camera and the last sent rotation to hit.
		Vec3 hit = RotationUtils.raycastBox(RotationUtils.getLastReportedRotation(),
			target.getBoundingBox());
		if(hit == null || RotationUtils.raycastBox(RotationUtils.getClientRotation(),
			target.getBoundingBox()) == null
			|| player.getEyePosition().distanceToSqr(hit) > attackRange.getValueSq()
			|| checkLOS.isChecked() && !BlockUtils.hasLineOfSight(hit))
			return;

		double attackSpeed = player.getAttributeValue(Attributes.ATTACK_SPEED);
		if(attackSpeed <= 0 || ticksSinceAttack < Math.ceil(cooldown.getValue() * 20 / attackSpeed)
			|| player.getAttackStrengthScale(0F) < cooldown.getValue())
			return;

		boolean canCrit = !player.isInWater() && !player.isInLava()
			&& !player.onClimbable() && !player.isFallFlying()
			&& !player.hasEffect(MobEffects.BLINDNESS)
			&& !player.hasEffect(MobEffects.SLOW_FALLING);
		if(smartCrits.isChecked() && canCrit)
		{
			if(player.onGround() && MC.options.keyJump.isDown())
				return;
			if(!player.onGround() && (player.fallDistance <= 0
				|| player.getDeltaMovement().y >= 0))
				return;
		}

		// Give the normal player tick time to send the sprint transition before
		// attacking. Never synthesize a sprint packet or hold the key down.
		if(!releasedLastTick)
		{
			MC.options.keyUp.setDown(false);
			MC.options.keySprint.setDown(false);
			player.setSprinting(false);
			forwardReleased = true;
			preparedTarget = target;
			preparedInAir = !player.onGround();
			return;
		}
		if(player.isSprinting())
			return;

		// This is the same attack and swing path used by upstream Killaura.
		MC.gameMode.attack(player, target);
		attackSwing.swing();
		ticksSinceAttack = 0;
	}

	private void restoreForward()
	{
		if(!forwardReleased)
			return;
		IKeyMapping.get(MC.options.keyUp).resetDownState();
		IKeyMapping.get(MC.options.keySprint).resetDownState();
		forwardReleased = false;
		preparedTarget = null;
		preparedInAir = false;
	}

	@Override
	public void onRender(PoseStack matrixStack, float partialTicks)
	{
		if(renderTarget == null || !damageIndicator.isChecked())
			return;
		
		float p = 1;
		if(renderTarget instanceof LivingEntity le && le.getMaxHealth() > 1e-5)
			p = 1 - le.getHealth() / le.getMaxHealth();
		float red = p * 2F;
		float green = 2 - red;
		float[] rgb = {red, green, 0};
		int quadColor = RenderUtils.toIntColor(rgb, 0.25F);
		int lineColor = RenderUtils.toIntColor(rgb, 0.5F);
		
		AABB box = EntityUtils.getLerpedBox(renderTarget, partialTicks);
		if(p < 1)
			box = box.deflate((1 - p) * 0.5 * box.getXsize(),
				(1 - p) * 0.5 * box.getYsize(), (1 - p) * 0.5 * box.getZsize());
		
		RenderUtils.drawSolidBox(matrixStack, box, quadColor, false);
		RenderUtils.drawOutlinedBox(matrixStack, box, lineColor, false);
	}
}
