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
import net.wurstclient.events.PostMotionListener;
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
import net.wurstclient.util.Rotation;
import net.wurstclient.util.RenderUtils;
import net.wurstclient.util.RotationUtils;

@SearchTags({"kill aura", "ForceField", "force field", "CrystalAura",
	"crystal aura", "AutoCrystal", "auto crystal", "crit aura"})
public final class KillauraHack extends Hack implements UpdateListener,
	PreMotionListener, HandleInputListener, PostMotionListener, RenderListener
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
	// The camera remains client-controlled. Only the player's sent look changes.
	private Rotation serverAim;
	private int jitterPreset;
	private int nextJitterPreset = 1;
	private int jitterAge;
	private int jitterDuration = 30;
	private int speedPreset;
	private int nextSpeedPreset = 1;
	private int speedAge;
	private int speedDuration = 50;
	private float yawJitter;
	private float pitchJitter;
	private float yawSpeed = 40;
	private float pitchSpeed = 12;
	private static final float[][] SPEED_PRESETS = {
		{40, 12}, {55, 15}, {30, 10}, {48, 18}, {60, 14},
		{35, 16}, {50, 13}, {44, 17}, {58, 11}, {32, 19},
		{46, 12}, {53, 15}, {37, 18}, {42, 13}, {57, 16},
		{34, 11}, {49, 20}, {62, 14}, {39, 17}, {52, 12}};
	private static final double[][] JITTER_PRESETS = {
		{90, 90, 12, 16, 1, 0}, {70, 80, 12, 11, 0, 1},
		{65, 90, 14, 10, 0, 0}, {70, 111, 12, 13, 1, 0},
		{66, 66, 12, 12, 0, 1}, {125, 135, 13.5, 13.5, 0, 1},
		{90, 70, 12, 7, 0, 1}, {240, 240, 14, 14, 0, 1},
		{133, 142, 11, 11, 1, 0}, {35, 110, 8, 18, 0, 1},
		{130, 95, 20, 8, 1, 0}, {65, 45, 16, 14, 0, 1},
		{42, 38, 9, 17, 1, 0}, {160, 140, 22, 5, 0, 1},
		{48, 68, 13, 15, 1, 0}, {28, 85, 10, 20, 0, 1},
		{100, 55, 7, 22, 1, 0}, {52, 92, 17, 11, 0, 1},
		{74, 33, 14, 13, 1, 0}, {115, 58, 19, 16, 0, 1}};
	private static final double[][] JITTER_PHASES = {
		{0, 0}, {0, 0}, {0, 0}, {0, 0}, {0, 0}, {0, 0}, {0, 0},
		{0, 0}, {0, 0}, {0, 0}, {0.8, 0}, {2.1, 0}, {0, 0},
		{0, 0}, {1.2, 0.4}, {0, 0}, {0, 0}, {2.7, 1.3}, {0, 0},
		{0.5, 2.4}};
	private Entity aimedEntity;
	private Vec3 pointStart;
	private Vec3 pointEnd;
	private int pointTicks;
	private int pointDuration;
	private boolean forwardReleased;
	private Entity preparedTarget;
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
		
		serverAim = null;
		aimedEntity = null;
		forwardReleased = false;
		ticksSinceAttack = Integer.MAX_VALUE;
		
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PreMotionListener.class, this);
		EVENTS.add(HandleInputListener.class, this);
		EVENTS.add(PostMotionListener.class, this);
		EVENTS.add(RenderListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(HandleInputListener.class, this);
		EVENTS.remove(PostMotionListener.class, this);
		restoreForward();
		serverAim = null;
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
			serverAim = null;
			aimedEntity = null;
			return;
		}

		if(serverAim == null)
			serverAim = RotationUtils.getLastReportedRotation();
		Rotation desired = RotationUtils.getNeededRotations(getMovingAimPoint(target));
		updatePresets();

		// Clamp jitter toward the chosen point if it would leave the hitbox.
		Rotation jittered = desired.add(yawJitter, pitchJitter).clampPitch();
		for(int i = 0; i < 8 && RotationUtils.raycastBox(jittered,
			target.getBoundingBox()) == null; i++)
			jittered = desired.add(yawJitter / (1 << (i + 1)),
				pitchJitter / (1 << (i + 1))).clampPitch();
		if(RotationUtils.raycastBox(jittered, target.getBoundingBox()) == null)
			jittered = desired;

		float scale = (float)(turnSpeed.getValue() / 1200.0);
		float yaw = RotationUtils.limitAngleChange(serverAim.yaw(), jittered.yaw(),
			Math.max(0.1F, yawSpeed * scale));
		float pitch = RotationUtils.limitAngleChange(serverAim.pitch(), jittered.pitch(),
			Math.max(0.1F, pitchSpeed * scale));
		serverAim = new Rotation(yaw, pitch).clampPitch();
		WURST.getRotationFaker().faceVectorPacket(
			MC.player.getEyePosition().add(serverAim.toLookVec().scale(10)));
	}

	private void updatePresets()
	{
		ThreadLocalRandom random = ThreadLocalRandom.current();
		if(++jitterAge >= jitterDuration)
		{
			jitterPreset = nextJitterPreset;
			nextJitterPreset = differentPreset(random, jitterPreset, JITTER_PRESETS.length);
			jitterAge = 0;
			jitterDuration = random.nextInt(20, 41);
		}
		if(++speedAge >= speedDuration)
		{
			speedPreset = nextSpeedPreset;
			nextSpeedPreset = differentPreset(random, speedPreset, SPEED_PRESETS.length);
			speedAge = 0;
			speedDuration = random.nextInt(40, 81);
		}
		double time = System.nanoTime() / 1_000_000.0;
		float j = smooth((float)jitterAge / jitterDuration);
		float y = lerp(jitterValue(jitterPreset, time, false),
			jitterValue(nextJitterPreset, time, false), j);
		float p = lerp(jitterValue(jitterPreset, time, true),
			jitterValue(nextJitterPreset, time, true), j);
		yawJitter += (y - yawJitter) * 0.6F;
		pitchJitter += (p - pitchJitter) * 0.6F;
		float v = smooth((float)speedAge / speedDuration);
		yawSpeed += (lerp(SPEED_PRESETS[speedPreset][0],
			SPEED_PRESETS[nextSpeedPreset][0], v) - yawSpeed) * 0.5F;
		pitchSpeed += (lerp(SPEED_PRESETS[speedPreset][1],
			SPEED_PRESETS[nextSpeedPreset][1], v) - pitchSpeed) * 0.5F;
	}

	private int differentPreset(ThreadLocalRandom random, int current, int count)
	{
		int next = random.nextInt(count - 1);
		return next >= current ? next + 1 : next;
	}

	private float jitterValue(int index, double time, boolean pitch)
	{
		double[] p = JITTER_PRESETS[index];
		double phase = time / p[pitch ? 1 : 0]
			+ JITTER_PHASES[index][pitch ? 1 : 0];
		double wave = p[pitch ? 5 : 4] == 1 ? Math.cos(phase) : Math.sin(phase);
		return (float)(wave * p[pitch ? 3 : 2]);
	}

	private float smooth(float x)
	{
		return x * x * (3 - 2 * x);
	}

	private float lerp(float a, float b, float t)
	{
		return a + (b - a) * t;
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
	public void onHandleInput()
	{
		restoreForward();
		LocalPlayer player = MC.player;
		if(!validTarget(player))
			return;
		if(RotationUtils.raycastBox(RotationUtils.getLastReportedRotation(),
			target.getBoundingBox()) == null)
			return;

		// Start the reset while the next tick can reach the attack threshold,
		// rather than waiting for full cooldown and then losing another tick.
		double speed = player.getAttributeValue(Attributes.ATTACK_SPEED);
		if(speed <= 0 || ticksSinceAttack + 1L < Math.ceil(cooldown.getValue() * 20 / speed)
			|| player.getAttackStrengthScale(1F) < cooldown.getValue())
			return;
		if(smartCrits.isChecked() && player.onGround() && MC.options.keyJump.isDown())
			return;
		if(smartCrits.isChecked() && !player.onGround()
			&& player.getDeltaMovement().y > 0.08)
			return;

		MC.options.keyUp.setDown(false);
		MC.options.keySprint.setDown(false);
		player.setSprinting(false);
		forwardReleased = true;
		preparedTarget = target;
	}

	@Override
	public void onPostMotion()
	{
		LocalPlayer player = MC.player;
		if(!forwardReleased || !validTarget(player) || preparedTarget != target
			|| player.isSprinting())
			return;
		Vec3 hit = RotationUtils.raycastBox(RotationUtils.getLastReportedRotation(),
			target.getBoundingBox());
		if(hit == null || player.getEyePosition().distanceToSqr(hit) > attackRange.getValueSq()
			|| checkLOS.isChecked() && !BlockUtils.hasLineOfSight(hit))
			return;
		double speed = player.getAttributeValue(Attributes.ATTACK_SPEED);
		if(speed <= 0 || ticksSinceAttack < Math.ceil(cooldown.getValue() * 20 / speed)
			|| player.getAttackStrengthScale(0F) < cooldown.getValue())
			return;

		boolean canCrit = !player.isInWater() && !player.isInLava()
			&& !player.onClimbable() && !player.isFallFlying()
			&& !player.hasEffect(MobEffects.BLINDNESS)
			&& !player.hasEffect(MobEffects.SLOW_FALLING);
		if(smartCrits.isChecked() && canCrit && !player.onGround()
			&& (player.fallDistance <= 0 || player.getDeltaMovement().y >= 0))
			return;
		if(smartCrits.isChecked() && player.onGround() && MC.options.keyJump.isDown())
			return;

		MC.gameMode.attack(player, target);
		attackSwing.swing();
		ticksSinceAttack = 0;
	}

	private boolean validTarget(LocalPlayer player)
	{
		return player != null && MC.gameMode != null && target != null
			&& target.isAlive() && !player.isPassenger() && !player.isUsingItem()
			&& !pauseOnContainers.shouldPause()
			&& (!onlySword.isChecked() || player.getMainHandItem().is(ItemTags.SWORDS))
			&& EntityUtils.distanceToHitboxSq(target) <= attackRange.getValueSq();
	}

	private void restoreForward()
	{
		if(!forwardReleased)
			return;
		IKeyMapping.get(MC.options.keyUp).resetDownState();
		IKeyMapping.get(MC.options.keySprint).resetDownState();
		forwardReleased = false;
		preparedTarget = null;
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
