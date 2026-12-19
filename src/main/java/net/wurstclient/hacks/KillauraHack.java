/*
 * Copyright (c) 2014-2026 Wurst-Imperium and contributors.
 *
 * This source code is subject to the terms of the GNU General Public
 * License, version 3. If a copy of the GPL was not distributed with this
 * file, You can obtain one at: https://www.gnu.org/licenses/gpl-3.0.txt
 */
package net.wurstclient.hacks;

import java.util.Random;
import java.util.stream.Stream;

import com.mojang.blaze3d.vertex.PoseStack;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.wurstclient.Category;
import net.wurstclient.SearchTags;
import net.wurstclient.events.HandleInputListener;
import net.wurstclient.events.PreMotionListener;
import net.wurstclient.events.RenderListener;
import net.wurstclient.events.UpdateListener;
import net.wurstclient.hack.Hack;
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
import net.wurstclient.util.RenderUtils;

@SearchTags({"kill aura", "ForceField", "force field", "CrystalAura",
	"crystal aura", "AutoCrystal", "auto crystal", "crit aura"})
public final class KillauraHack extends Hack implements UpdateListener,
	PreMotionListener, HandleInputListener, RenderListener
{
	private final SliderSetting attackRange =
		new SliderSetting("Attack Range", 3.0, 1.0, 6.0, 0.05,
			ValueDisplay.DECIMAL);
	
	private final SliderSetting aimRange = new SliderSetting("Aim Range", 6.0,
		1.0, 10.0, 0.05, ValueDisplay.DECIMAL);
	
	private final SliderSetting critMin = new SliderSetting(
		"Crit Cooldown Min", 0.89, 0.75, 1.0, 0.01, ValueDisplay.DECIMAL);
	
	private final SliderSetting critMax = new SliderSetting(
		"Crit Cooldown Max", 0.93, 0.75, 1.0, 0.01, ValueDisplay.DECIMAL);
	
	private final SliderSetting maxTurnSpeed = new SliderSetting(
		"Max Turn Speed", 45.0, 5.0, 180.0, 1.0,
		ValueDisplay.DEGREES.withSuffix("/tick"));
	
	private final SliderSetting minTurnSpeed = new SliderSetting(
		"Min Turn Speed", 15.0, 1.0, 180.0, 1.0,
		ValueDisplay.DEGREES.withSuffix("/tick"));
	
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
	
	private final Random random = new Random();
	
	private Entity target;
	private Entity renderTarget;
	private float currentYaw;
	private float currentPitch;
	private boolean rotationReady;
	
	public KillauraHack()
	{
		super("Killaura");
		setCategory(Category.COMBAT);
		
		addSetting(attackRange);
		addSetting(aimRange);
		addSetting(critMin);
		addSetting(critMax);
		addSetting(maxTurnSpeed);
		addSetting(minTurnSpeed);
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
		WURST.getHax().fightBotHack.setEnabled(false);
		WURST.getHax().killauraLegitHack.setEnabled(false);
		WURST.getHax().multiAuraHack.setEnabled(false);
		WURST.getHax().protectHack.setEnabled(false);
		WURST.getHax().triggerBotHack.setEnabled(false);
		WURST.getHax().tpAuraHack.setEnabled(false);
		
		currentYaw = MC.player != null ? MC.player.getYRot() : 0.0F;
		currentPitch = MC.player != null ? MC.player.getXRot() : 0.0F;
		rotationReady = false;
		
		EVENTS.add(UpdateListener.class, this);
		EVENTS.add(PreMotionListener.class, this);
		EVENTS.add(HandleInputListener.class, this);
		EVENTS.add(RenderListener.class, this);
	}
	
	@Override
	protected void onDisable()
	{
		EVENTS.remove(UpdateListener.class, this);
		EVENTS.remove(PreMotionListener.class, this);
		EVENTS.remove(HandleInputListener.class, this);
		EVENTS.remove(RenderListener.class, this);
		
		target = null;
		renderTarget = null;
	}
	
	@Override
	public void onUpdate()
	{
		target = null;
		renderTarget = null;
		
		if(pauseOnContainers.shouldPause())
			return;
		
		LocalPlayer player = MC.player;
		if(player == null)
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
		LocalPlayer player = MC.player;
		if(player == null)
			return;
		
		if(target == null)
		{
			// Нет цели — просто смотрим вверх
			sendRotation(player, player.getYRot(), -89.0F);
			rotationReady = false;
			return;
		}
		
		Vec3 aim = aimAt.getAimPoint(target);
		Vec3 eye = player.getEyePosition();
		double dx = aim.x - eye.x;
		double dy = aim.y - eye.y;
		double dz = aim.z - eye.z;
		double horiz = Math.sqrt(dx * dx + dz * dz);
		
		float desiredYaw = (float)Math.toDegrees(Math.atan2(-dx, dz));
		float desiredPitch =
			(float)-Math.toDegrees(Math.atan2(dy, Math.max(horiz, 1e-5)));
		
		boolean falling = !player.onGround() && player.fallDistance > 0.0F
			&& player.getDeltaMovement().y < 0.0;
		double charge = player.getAttackStrengthScale(0.5F);
		double min = Math.min(critMin.getValue(), critMax.getValue());
		
		if(falling && charge >= min)
		{
			// В окне крита плавно доводим до цели
			float speed = random.nextFloat()
				* (maxTurnSpeed.getValue() - minTurnSpeed.getValue())
				+ minTurnSpeed.getValue();
			
			currentYaw = approachAngle(currentYaw, desiredYaw, speed);
			currentPitch = approachAngle(currentPitch, desiredPitch, speed);
			
			sendRotation(player, currentYaw, currentPitch);
			
			// Готовы бить, если довернулись достаточно близко
			rotationReady = Math.abs(wrap(currentYaw - desiredYaw)) < 5.0F
				&& Math.abs(currentPitch - desiredPitch) < 5.0F;
			
		}else
		{
			// Вне крита — смотрим вверх и медленно крутимся
			currentYaw += (random.nextFloat() * 2.0F - 1.0F) * 3.0F;
			currentPitch = approachAngle(currentPitch, -89.0F, 5.0F);
			
			sendRotation(player, currentYaw, currentPitch);
			rotationReady = false;
		}
	}
	
	private void sendRotation(LocalPlayer player, float yaw, float pitch)
	{
		double yawRad = Math.toRadians(yaw);
		double pitchRad = Math.toRadians(pitch);
		Vec3 look = new Vec3(
			-Math.sin(yawRad) * Math.cos(pitchRad), -Math.sin(pitchRad),
			Math.cos(yawRad) * Math.cos(pitchRad));
		Vec3 vec = player.getEyePosition().add(look.scale(10.0));
		
		WURST.getRotationFaker().faceVectorPacket(vec);
	}
	
	private float approachAngle(float current, float target, float maxStep)
	{
		float diff = wrap(target - current);
		if(Math.abs(diff) <= maxStep)
			return target;
		return current + Math.signum(diff) * maxStep;
	}
	
	private float wrap(float angle)
	{
		angle %= 360.0F;
		if(angle >= 180.0F)
			angle -= 360.0F;
		if(angle < -180.0F)
			angle += 360.0F;
		return angle;
	}
	
	@Override
	public void onHandleInput()
	{
		if(target == null || !rotationReady)
			return;
		
		LocalPlayer player = MC.player;
		if(player == null)
			return;
		
		if(EntityUtils.distanceToHitboxSq(target) > attackRange.getValueSq())
			return;
		
		boolean falling = !player.onGround() && player.fallDistance > 0.0F
			&& player.getDeltaMovement().y < 0.0;
		double charge = player.getAttackStrengthScale(0.5F);
		double min = Math.min(critMin.getValue(), critMax.getValue());
		
		if(!falling || charge < min)
			return;
		
		// Поворот уже отправлен в этом тике (onPreMotion).
		MC.gameMode.attack(player, target);
		attackSwing.swing();
		
		target = null;
		rotationReady = false;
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
