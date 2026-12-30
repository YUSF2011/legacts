package smp.legacy;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.serialization.JsonOps;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.Map.Entry;
import java.util.concurrent.ThreadLocalRandom;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.AfterDeath;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.ServerStopping;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.EndTick;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents.After;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.Disconnect;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.Join;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.Filterable;
import net.minecraft.util.Prediction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.CraftingMenu;
import net.minecraft.world.inventory.InventoryMenu;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.WrittenBookContent;
import net.minecraft.world.level.ItemLike;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.IronBarsBlock;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.WallBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.stats.Stats;
import net.minecraft.world.Container;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.MenuType;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.Enchantments;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.network.protocol.game.ClientboundAddEntityPacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityDataPacket;
import com.mojang.math.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import smp.legacy.mixin.BlockDisplayAccessor;
import smp.legacy.mixin.DisplayAccessor;

public class LegacySmp implements ModInitializer {
   private static final int RUIN_AFTER_DAYS = 14;
   private static final int RUIN_RADIUS = 12;
   private final Map<String, BlockPos> pos1 = new HashMap<>();
   private final Map<String, BlockPos> pos2 = new HashMap<>();
   private final Gson gson = new GsonBuilder().setPrettyPrinting().create();
   private LegacySmp.Data data;
   private Path file;
   private MinecraftServer server;
   private int ticks;
   private boolean dirty;
   private final Map<String, Preview> previews = new HashMap<>();
   private final Map<String, Integer> chosen = new HashMap<>();
   private static final String TOOL = "legacy_smp_tool";
   private static LegacySmp instance;
   private final Map<String, ChestCorner> chest1 = new HashMap<>();
   private final Map<String, ChestCorner> chest2 = new HashMap<>();
   private final Map<String, Integer> turns = new HashMap<>();

   public void onInitialize() {
      instance = this;
      ServerLifecycleEvents.SERVER_STARTED.register(this::load);
      ServerLifecycleEvents.SERVER_STOPPING.register((ServerStopping)s -> this.save());
      ServerPlayConnectionEvents.JOIN.register((Join)(handler, sender, s) -> {
         ServerPlayer p = handler.player;
         this.touch(p);
         this.starterKit(p);
         List<JsonElement> items = this.data.waiting.remove(id(p));
         if (items != null) {
            items.forEach(j -> give(p, this.decode(j)));
            say(p, "Something arrived while you were away.");
            this.save();
         }
      });
      ServerPlayConnectionEvents.DISCONNECT.register((Disconnect)(handler, s) -> {
         this.touch(handler.player);
         this.previews.remove(id(handler.player));
      });
      PlayerBlockBreakEvents.AFTER.register((After)(level, player, pos, state, blockEntity) -> {
         if (level instanceof ServerLevel serverLevel && this.data.placed.remove(key(serverLevel, pos)) != null) {
            this.dirty = true;
         }

         ItemStack tool = player.getMainHandItem();
         if (tool.isDamageableItem() && !hasLore(tool, "First used by ")) {
            addLore(tool, "First used by " + player.getName().getString());
         }
      });
      ServerLivingEntityEvents.AFTER_DEATH.register((AfterDeath)(entity, source) -> {
         if (source.getEntity() instanceof ServerPlayer p) {
            String type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getPath();

            String deed = switch (type) {
               case "ender_dragon" -> "slew the Ender Dragon";
               case "wither" -> "destroyed a Wither";
               case "warden" -> "felled a Warden";
               case "elder_guardian" -> "defeated an Elder Guardian";
               default -> null;
            };
            if (deed != null) {
               ItemStack weapon = p.getMainHandItem();
               if (weapon.isDamageableItem()) {
                  addLore(weapon, p.getName().getString() + " " + deed);
               }

               this.record(p.getName().getString() + " " + deed);
            }
         }
      });
      ServerTickEvents.END_SERVER_TICK.register((EndTick)s -> {
         if (++this.ticks % 1200 == 0) {
            this.decay();
            if (this.dirty) {
               this.save();
            }
         }

         s.getPlayerList().getPlayers().forEach(this::stampCrafted);
         if (this.ticks % 20 == 0) {
            s.getPlayerList().getPlayers().forEach(this::checkNames);
         }
      });
      UseBlockCallback.EVENT.register((player, level, hand, hit) -> {
         if (hand != InteractionHand.MAIN_HAND || !(player instanceof ServerPlayer p)) {
            return InteractionResult.PASS;
         }

         String tool = toolType(p.getMainHandItem());
         if (tool.equals("save")) {
            this.toolCorner(p, this.pos2, 2, hit.getBlockPos());
            return InteractionResult.SUCCESS;
         } else if (tool.equals("load")) {
            BlockPos clicked = hit.getBlockPos();
            this.loadAt(p, p.level().getBlockState(clicked).canBeReplaced() ? clicked : clicked.relative(hit.getDirection()));
            return InteractionResult.SUCCESS;
         }

         return InteractionResult.PASS;
      });
      AttackBlockCallback.EVENT.register((player, level, hand, pos, direction) -> {
         if (!(player instanceof ServerPlayer p)) {
            return InteractionResult.PASS;
         }

         String tool = toolType(p.getMainHandItem());
         if (tool.equals("save")) {
            this.toolCorner(p, this.pos1, 1, pos);
            return InteractionResult.SUCCESS;
         } else if (tool.equals("load")) {
            this.nextBlueprint(p);
            return InteractionResult.SUCCESS;
         }

         return InteractionResult.PASS;
      });
      CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> {
         dispatcher.register(Commands.literal("quest")
            .then(run("post", this::postQuest))
            .then(run("list", this::listQuests))
            .then(withId("complete", this::completeQuest))
            .then(withId("cancel", this::cancelQuest)));
         dispatcher.register(Commands.literal("mail")
            .then(Commands.literal("send").then(Commands.argument("player", EntityArgument.player())
               .executes(c -> this.sendMail(player(c.getSource()), EntityArgument.getPlayer(c, "player")))))
            .then(run("list", this::listMail))
            .then(withId("take", this::takeMail))
            .then(withId("deliver", this::deliverMail))
            .then(withId("drop", this::dropMail)));
         dispatcher.register(Commands.literal("blueprint")
            .then(run("pos1", p -> this.corner(p, this.pos1, 1)))
            .then(run("pos2", p -> this.corner(p, this.pos2, 2)))
            .then(Commands.literal("load").then(run("tool", this::loadTool)))
            .then(Commands.literal("save").then(run("tool", this::saveTool)).then(Commands.argument("name", StringArgumentType.greedyString())
               .executes(c -> this.saveBlueprint(player(c.getSource()), StringArgumentType.getString(c, "name")))))
            .then(run("shop", this::shop))
            .then(run("rotate", this::rotate))
            .then(Commands.literal("chest")
               .then(run("pos1", p -> this.chestCorner(p, this.chest1, 1)))
               .then(run("pos2", p -> this.chestCorner(p, this.chest2, 2)))
               .then(run("clear", this::clearChests)))
            .then(withId("info", this::blueprintInfo))
            .then(withId("buy", this::buyBlueprint))
            .then(withId("preview", this::previewBlueprint))
            .then(Commands.literal("preview").then(run("off", this::previewOff)))
            .then(withId("paste", this::pasteBlueprint))
            .then(withId("remove", this::removeBlueprint))
            .then(Commands.literal("rate").then(Commands.argument("id", IntegerArgumentType.integer(1))
               .then(Commands.argument("stars", IntegerArgumentType.integer(1, 5))
                  .executes(c -> this.rate(player(c.getSource()), IntegerArgumentType.getInteger(c, "id"), IntegerArgumentType.getInteger(c, "stars")))))));
         dispatcher.register(Commands.literal("chronicle").executes(c -> this.chronicle(player(c.getSource()))));
         dispatcher.register(Commands.literal("homestead").executes(c -> this.claim(player(c.getSource()))));
      });
   }

   private interface PlayerAction {
      int run(ServerPlayer p);
   }

   private interface IdAction {
      int run(ServerPlayer p, int id);
   }

   private static LiteralArgumentBuilder<CommandSourceStack> run(String name, PlayerAction action) {
      return Commands.literal(name).executes(c -> action.run(player(c.getSource())));
   }

   private static LiteralArgumentBuilder<CommandSourceStack> withId(String name, IdAction action) {
      return Commands.literal(name).then(Commands.argument("id", IntegerArgumentType.integer(1))
         .executes(c -> action.run(player(c.getSource()), IntegerArgumentType.getInteger(c, "id"))));
   }

   private int postQuest(ServerPlayer p) {
      ItemStack reward = p.getMainHandItem();
      ItemStack wanted = p.getOffhandItem();
      if (!reward.isEmpty() && !wanted.isEmpty()) {
         LegacySmp.Quest q = new LegacySmp.Quest();
         q.id = this.data.nextId++;
         q.owner = id(p);
         q.ownerName = p.getName().getString();
         q.reward = this.encode(reward);
         q.wanted = this.encode(wanted);
         p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
         this.data.quests.add(q);
         this.save();
         return say(p, "Quest #" + q.id + " posted.");
      } else {
         return say(p, "Hold the reward in your main hand and a sample of what you want in your off hand.");
      }
   }

   private int listQuests(ServerPlayer p) {
      if (this.data.quests.isEmpty()) {
         return say(p, "There are no quests.");
      } else {
         for (LegacySmp.Quest q : this.data.quests) {
            say(p, "#" + q.id + " " + q.ownerName + " wants " + describe(this.decode(q.wanted)) + " for " + describe(this.decode(q.reward)));
         }

         return 1;
      }
   }

   private int completeQuest(ServerPlayer p, int questId) {
      LegacySmp.Quest q = this.data.quests.stream().filter(x -> x.id == questId).findFirst().orElse(null);
      if (q == null) {
         return say(p, "No such quest.");
      } else if (q.owner.equals(id(p))) {
         return say(p, "You cannot complete your own quest.");
      } else {
         ItemStack wanted = this.decode(q.wanted);
         ItemStack reward = this.decode(q.reward);
         Inventory inv = p.getInventory();
         int have = 0;

         for (int i = 0; i < inv.getContainerSize(); i++) {
            if (ItemStack.isSameItemSameComponents(inv.getItem(i), wanted)) {
               have += inv.getItem(i).getCount();
            }
         }

         if (have < wanted.getCount()) {
            return say(p, "You need " + describe(wanted) + ".");
         } else {
            int left = wanted.getCount();

            for (int ix = 0; ix < inv.getContainerSize() && left > 0; ix++) {
               ItemStack s = inv.getItem(ix);
               if (ItemStack.isSameItemSameComponents(s, wanted)) {
                  int n = Math.min(left, s.getCount());
                  s.shrink(n);
                  left -= n;
               }
            }

            this.data.quests.remove(q);
            this.deliver(q.owner, wanted);
            give(p, reward);
            this.record(p.getName().getString() + " completed a quest for " + q.ownerName);
            return say(p, "Quest complete.");
         }
      }
   }

   private int cancelQuest(ServerPlayer p, int questId) {
      LegacySmp.Quest q = this.data.quests.stream().filter(x -> x.id == questId && x.owner.equals(id(p))).findFirst().orElse(null);
      if (q == null) {
         return say(p, "That is not your quest.");
      } else {
         ItemStack reward = this.decode(q.reward);
         this.data.quests.remove(q);
         give(p, reward);
         this.save();
         return say(p, "Quest cancelled.");
      }
   }

   private int sendMail(ServerPlayer p, ServerPlayer to) {
      ItemStack item = p.getMainHandItem();
      if (item.isEmpty()) {
         return say(p, "Hold the parcel in your main hand.");
      } else if (to == p) {
         return say(p, "You cannot mail yourself.");
      } else {
         LegacySmp.Parcel m = new LegacySmp.Parcel();
         m.id = this.data.nextId++;
         m.from = id(p);
         m.fromName = p.getName().getString();
         m.to = id(to);
         m.toName = to.getName().getString();
         m.item = this.encode(item);
         ItemStack pay = p.getOffhandItem();
         if (!pay.isEmpty()) {
            m.pay = this.encode(pay);
         }

         p.setItemInHand(InteractionHand.MAIN_HAND, ItemStack.EMPTY);
         p.setItemInHand(InteractionHand.OFF_HAND, ItemStack.EMPTY);
         this.data.parcels.add(m);
         this.save();
         return say(p, "Parcel #" + m.id + " is waiting for a courier.");
      }
   }

   private int listMail(ServerPlayer p) {
      if (this.data.parcels.isEmpty()) {
         return say(p, "The post office is empty.");
      } else {
         for (LegacySmp.Parcel m : this.data.parcels) {
            say(
               p,
               "#"
                  + m.id
                  + " from "
                  + m.fromName
                  + " to "
                  + m.toName
                  + (m.pay == null ? "" : ", pays " + describe(this.decode(m.pay)))
                  + (m.courier == null ? "" : " (on its way)")
            );
         }

         return 1;
      }
   }

   private LegacySmp.Parcel parcel(int parcelId) {
      return this.data.parcels.stream().filter(x -> x.id == parcelId).findFirst().orElse(null);
   }

   private int takeMail(ServerPlayer p, int parcelId) {
      LegacySmp.Parcel m = this.parcel(parcelId);
      if (m != null && m.courier == null) {
         if (!m.from.equals(id(p)) && !m.to.equals(id(p))) {
            m.courier = id(p);
            this.save();
            return say(p, "Find " + m.toName + ", stand close and use /mail deliver " + m.id);
         } else {
            return say(p, "Someone else has to carry this one.");
         }
      } else {
         return say(p, "That parcel is not available.");
      }
   }

   private int deliverMail(ServerPlayer p, int parcelId) {
      LegacySmp.Parcel m = this.parcel(parcelId);
      if (m != null && id(p).equals(m.courier)) {
         ServerPlayer to = this.server.getPlayerList().getPlayer(UUID.fromString(m.to));
         if (to != null && to.level() == p.level() && !(to.distanceTo(p) > 5.0F)) {
            ItemStack item = this.decode(m.item);
            ItemStack pay = m.pay == null ? ItemStack.EMPTY : this.decode(m.pay);
            this.data.parcels.remove(m);
            give(to, item);
            give(p, pay);
            say(to, "A parcel from " + m.fromName + " has arrived.");
            this.save();
            return say(p, "Delivered.");
         } else {
            return say(p, "Get closer to " + m.toName + ".");
         }
      } else {
         return say(p, "You are not carrying that parcel.");
      }
   }

   private int dropMail(ServerPlayer p, int parcelId) {
      LegacySmp.Parcel m = this.parcel(parcelId);
      if (m != null && id(p).equals(m.courier)) {
         m.courier = null;
         this.save();
         return say(p, "Returned to the post office.");
      } else if (m != null && m.courier == null && m.from.equals(id(p))) {
         ItemStack item = this.decode(m.item);
         ItemStack pay = m.pay == null ? ItemStack.EMPTY : this.decode(m.pay);
         this.data.parcels.remove(m);
         give(p, item);
         give(p, pay);
         this.save();
         return say(p, "Parcel taken back.");
      } else {
         return say(p, "You cannot drop that parcel.");
      }
   }

   private int chronicle(ServerPlayer p) {
      if (this.data.history.isEmpty()) {
         return say(p, "Nothing worth writing down has happened yet.");
      } else {
         List<Filterable<Component>> pages = new ArrayList<>();

         for (int i = this.data.history.size() - 1; i >= 0 && pages.size() < 50; i--) {
            pages.add(Filterable.passThrough(Component.literal(this.data.history.get(i))));
         }

         ItemStack book = new ItemStack(Items.WRITTEN_BOOK);
         book.set(DataComponents.WRITTEN_BOOK_CONTENT, new WrittenBookContent(Filterable.passThrough("Chronicle"), "The World", 0, pages, true));
         give(p, book);
         return 1;
      }
   }

   private int claim(ServerPlayer p) {
      LegacySmp.Claim c = new LegacySmp.Claim();
      c.dimension = p.level().dimension().toString();
      c.x = p.blockPosition().getX();
      c.y = p.blockPosition().getY();
      c.z = p.blockPosition().getZ();
      c.lastSeen = System.currentTimeMillis();
      this.data.claims.put(id(p), c);
      this.save();
      return say(p, "This is now your homestead.");
   }

   private void decay() {
      long cutoff = System.currentTimeMillis() - 1209600000L;
      ThreadLocalRandom r = ThreadLocalRandom.current();
      this.data.claims.forEach((owner, c) -> {
         if (c.lastSeen <= cutoff && this.server.getPlayerList().getPlayer(UUID.fromString(owner)) == null) {
            for (ServerLevel level : this.server.getAllLevels()) {
               if (level.dimension().toString().equals(c.dimension)) {
                  for (int i = 0; i < 10; i++) {
                     BlockPos pos = new BlockPos(c.x + r.nextInt(-12, 13), c.y + r.nextInt(-3, 10), c.z + r.nextInt(-12, 13));
                     if (level.hasChunkAt(pos)) {
                        BlockState state = level.getBlockState(pos);
                        if (state.is(Blocks.COBBLESTONE)) {
                           level.setBlockAndUpdate(pos, Blocks.MOSSY_COBBLESTONE.defaultBlockState());
                        } else if (state.is(Blocks.STONE_BRICKS)) {
                           level.setBlockAndUpdate(pos, (r.nextBoolean() ? Blocks.MOSSY_STONE_BRICKS : Blocks.CRACKED_STONE_BRICKS).defaultBlockState());
                        }
                     }
                  }
               }
            }
         }
      });
   }

   private void checkNames(ServerPlayer p) {
      Inventory inv = p.getInventory();

      for (int i = 0; i < inv.getContainerSize(); i++) {
         ItemStack stack = inv.getItem(i);
         Component custom = (Component)stack.get(DataComponents.CUSTOM_NAME);
         if (custom != null) {
            String name = custom.getString().trim().toLowerCase(Locale.ROOT);
            String mark = ((CustomData)stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)).copyTag().getStringOr("legacy_smp_name", "");
            if (!mark.equals(name)) {
               if (this.data.names.add(name)) {
                  CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString("legacy_smp_name", name));
                  this.save();
               } else {
                  stack.remove(DataComponents.CUSTOM_NAME);
                  say(p, "The name \"" + custom.getString() + "\" is already taken.");
               }
            }
         }
      }
   }

   private void stampCrafted(ServerPlayer p) {
      AbstractContainerMenu menu = p.containerMenu;
      if (menu instanceof CraftingMenu || menu instanceof InventoryMenu) {
         ItemStack result = menu.getSlot(0).getItem();
         if (!result.isEmpty() && result.isDamageableItem() && !hasLore(result, "Forged by ")) {
            addLore(result, "Forged by " + p.getName().getString() + " since " + LocalDate.now());
         }
      }
   }

   private static boolean hasLore(ItemStack stack, String start) {
      return ((ItemLore)stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY)).lines().stream().anyMatch(line -> line.getString().startsWith(start));
   }

   private int corner(ServerPlayer p, Map<String, BlockPos> corners, int number) {
      corners.put(id(p), p.blockPosition());
      return say(p, "Corner " + number + " set at your feet.");
   }

   private static boolean allowed(ServerLevel level, BlockPos pos, BlockState state) {
      if (state.isAir() || state.hasBlockEntity() || !state.getFluidState().isEmpty()) {
         return false;
      } else if (state.is(Blocks.RESPAWN_ANCHOR)) {
         return false;
      } else if (state.getBlock().asItem() instanceof BlockItem item && item.getBlock() == state.getBlock()) {
         Block block = state.getBlock();
         return block instanceof SlabBlock
            || block instanceof StairBlock
            || block instanceof FenceBlock
            || block instanceof WallBlock
            || block instanceof IronBarsBlock
            || state.isCollisionShapeFullBlock(level, pos);
      } else {
         return false;
      }
   }

   private int saveBlueprint(ServerPlayer p, String name) {
      BlockPos a = this.pos1.get(id(p));
      BlockPos b = this.pos2.get(id(p));
      if (a != null && b != null) {
         ItemStack price = p.getMainHandItem();
         if (!toolType(price).isEmpty()) {
            return say(p, "Switch to the price item first. The tool cannot be the price.");
         } else if (price.isEmpty()) {
            return say(p, "Hold the price in your main hand, for example 5 diamonds.");
         } else {
            BlockPos min = new BlockPos(Math.min(a.getX(), b.getX()), Math.min(a.getY(), b.getY()), Math.min(a.getZ(), b.getZ()));
            long sx = Math.abs(a.getX() - b.getX()) + 1L;
            long sy = Math.abs(a.getY() - b.getY()) + 1L;
            long sz = Math.abs(a.getZ() - b.getZ()) + 1L;
            if (sx <= 32L && sy <= 32L && sz <= 32L && sx * sy * sz <= 4096L) {
               ServerLevel level = p.level();
               LegacySmp.Blueprint bp = new LegacySmp.Blueprint();

               int skipped = 0;

               for (int x = 0; x < sx; x++) {
                  for (int y = 0; y < sy; y++) {
                     for (int z = 0; z < sz; z++) {
                        BlockPos pos = min.offset(x, y, z);
                        if (!level.hasChunkAt(pos)) {
                           return say(p, "Stand closer to the whole build.");
                        }

                        BlockState state = level.getBlockState(pos);
                        if (allowed(level, pos, state) && !this.placedBy(p, level, pos)) {
                           skipped++;
                        } else if (allowed(level, pos, state)) {
                           LegacySmp.Part part = new LegacySmp.Part();
                           part.x = x;
                           part.y = y;
                           part.z = z;
                           part.state = (JsonElement)BlockState.CODEC.encodeStart(JsonOps.INSTANCE, state).getOrThrow();
                           bp.parts.add(part);
                        }
                     }
                  }
               }

               if (bp.parts.isEmpty()) {
                  return say(p, "There is nothing there that you can sell. Only blocks you placed yourself count.");
               } else {
                  bp.id = this.data.nextId++;
                  bp.owner = id(p);
                  bp.ownerName = p.getName().getString();
                  bp.name = name;
                  bp.price = this.encode(price);
                  this.data.blueprints.add(bp);
                  this.save();
                  if (skipped > 0) {
                     say(p, skipped + " blocks were left out because you did not place them.");
                  }

                  return say(p, "Blueprint #" + bp.id + " is in the shop with " + bp.parts.size() + " blocks.");
               }
            } else {
               return say(p, "Too big. The limit is 4096 blocks and 32 per side.");
            }
         }
      } else {
         return say(p, "Use /blueprint pos1 and /blueprint pos2 first.");
      }
   }

   private LegacySmp.Blueprint blueprint(int blueprintId) {
      return this.data.blueprints.stream().filter(x -> x.id == blueprintId).findFirst().orElse(null);
   }

   private static boolean owns(ServerPlayer p, LegacySmp.Blueprint bp) {
      return bp.owner.equals(id(p)) || bp.buyers.contains(id(p));
   }

   private int shop(ServerPlayer p) {
      if (this.data.blueprints.isEmpty()) {
         return say(p, "The blueprint shop is empty.");
      }

      p.openMenu(new SimpleMenuProvider((containerId, inventory, player) -> new ShopMenu(containerId, inventory, p), Component.literal("Blueprint Shop")));
      return 1;
   }

   private static String stars(Blueprint bp) {
      if (bp.ratings.isEmpty()) {
         return "No ratings yet";
      }

      double average = bp.ratings.values().stream().mapToInt(Integer::intValue).average().orElse(0);
      int full = (int)Math.round(average);
      return "\u2605".repeat(full) + "\u2606".repeat(5 - full) + " " + String.format(Locale.ROOT, "%.1f", average) + " (" + bp.ratings.size() + ")";
   }

   private int rate(ServerPlayer p, int blueprintId, int stars) {
      Blueprint bp = this.blueprint(blueprintId);
      if (bp == null) {
         return say(p, "No such blueprint.");
      } else if (bp.owner.equals(id(p))) {
         return say(p, "You cannot rate your own blueprint.");
      } else if (!bp.buyers.contains(id(p))) {
         return say(p, "Buy it before you rate it.");
      }

      bp.ratings.put(id(p), stars);
      this.save();
      return say(p, "You gave " + bp.name + " " + stars + " stars.");
   }

   private int rotate(ServerPlayer p) {
      int turn = this.turns.merge(id(p), 1, (a, b) -> (a + b) % 4);
      Preview preview = this.previews.get(id(p));
      if (preview != null) {
         this.showPreview(p, preview.blueprintId(), preview.origin());
      }

      return say(p, "Blueprint rotation: " + turn * 90 + " degrees.");
   }

   private record Placement(BlockPos pos, BlockState state) {
   }

   private List<Placement> layout(ServerPlayer p, Blueprint bp, BlockPos origin) {
      int turn = this.turns.getOrDefault(id(p), 0);
      int maxX = bp.parts.stream().mapToInt(part -> part.x).max().orElse(0);
      int maxZ = bp.parts.stream().mapToInt(part -> part.z).max().orElse(0);
      List<Placement> result = new ArrayList<>();

      for (Part part : bp.parts) {
         BlockState state = stateOf(part);
         int x = part.x;
         int z = part.z;
         Rotation rotation = Rotation.NONE;
         if (turn == 1) {
            x = maxZ - part.z;
            z = part.x;
            rotation = Rotation.CLOCKWISE_90;
         } else if (turn == 2) {
            x = maxX - part.x;
            z = maxZ - part.z;
            rotation = Rotation.CLOCKWISE_180;
         } else if (turn == 3) {
            x = part.z;
            z = maxX - part.x;
            rotation = Rotation.COUNTERCLOCKWISE_90;
         }

         result.add(new Placement(origin.offset(x, part.y, z), state.rotate(rotation)));
      }

      return result;
   }

   private static String key(ServerLevel level, BlockPos pos) {
      return level.dimension() + ";" + pos.getX() + ";" + pos.getY() + ";" + pos.getZ();
   }

   private static String mark(ServerPlayer p, ServerLevel level, BlockPos pos) {
      return id(p) + "|" + BuiltInRegistries.BLOCK.getKey(level.getBlockState(pos).getBlock());
   }

   public static void placed(ServerLevel level, BlockPos pos, ServerPlayer p) {
      if (instance != null && instance.data != null) {
         instance.data.placed.put(key(level, pos), mark(p, level, pos));
         instance.dirty = true;
      }
   }

   private boolean placedBy(ServerPlayer p, ServerLevel level, BlockPos pos) {
      return mark(p, level, pos).equals(this.data.placed.get(key(level, pos)));
   }

   private record ChestCorner(String dimension, BlockPos pos) {
   }

   private int chestCorner(ServerPlayer p, Map<String, ChestCorner> corners, int number) {
      if (p.pick(5.0, 1.0F, false) instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
         corners.put(id(p), new ChestCorner(p.level().dimension().toString(), hit.getBlockPos()));
         say(p, "Chest corner " + number + " set on the block you are looking at.");
         if (this.chest1.containsKey(id(p)) && this.chest2.containsKey(id(p))) {
            say(p, "Your own chests in this area: " + this.chests(p).size());
         }

         return 1;
      }

      return say(p, "Look at a block within reach.");
   }

   private int clearChests(ServerPlayer p) {
      this.chest1.remove(id(p));
      this.chest2.remove(id(p));
      return say(p, "Chest selection cleared.");
   }

   private List<Container> chests(ServerPlayer p) {
      List<Container> result = new ArrayList<>();
      ChestCorner a = this.chest1.get(id(p));
      ChestCorner b = this.chest2.get(id(p));
      ServerLevel level = p.level();
      String dimension = level.dimension().toString();
      if (a == null || b == null || !a.dimension().equals(dimension) || !b.dimension().equals(dimension)) {
         return result;
      }

      long sx = Math.abs(a.pos().getX() - b.pos().getX()) + 1L;
      long sy = Math.abs(a.pos().getY() - b.pos().getY()) + 1L;
      long sz = Math.abs(a.pos().getZ() - b.pos().getZ()) + 1L;
      if (sx > 32L || sy > 32L || sz > 32L || sx * sy * sz > 4096L) {
         say(p, "The chest area is too big, so chests are ignored.");
         return result;
      }

      BlockPos min = new BlockPos(Math.min(a.pos().getX(), b.pos().getX()), Math.min(a.pos().getY(), b.pos().getY()), Math.min(a.pos().getZ(), b.pos().getZ()));

      for (int x = 0; x < sx; x++) {
         for (int y = 0; y < sy; y++) {
            for (int z = 0; z < sz; z++) {
               BlockPos pos = min.offset(x, y, z);
               if (level.hasChunkAt(pos) && this.placedBy(p, level, pos)) {
                  BlockEntity entity = level.getBlockEntity(pos);
                  if (entity instanceof ChestBlockEntity chest) {
                     result.add(chest);
                  } else if (entity instanceof BarrelBlockEntity barrel) {
                     result.add(barrel);
                  }
               }
            }
         }
      }

      return result;
   }

   private List<Container> sources(ServerPlayer p) {
      List<Container> result = this.chests(p);
      result.add(p.getInventory());
      return result;
   }

   private static int count(List<Container> sources, ItemStack sample) {
      int have = 0;

      for (Container container : sources) {
         for (int i = 0; i < container.getContainerSize(); i++) {
            if (ItemStack.isSameItemSameComponents(container.getItem(i), sample)) {
               have += container.getItem(i).getCount();
            }
         }
      }

      return have;
   }

   private static void take(List<Container> sources, ItemStack sample, int amount) {
      for (Container container : sources) {
         for (int i = 0; i < container.getContainerSize() && amount > 0; i++) {
            ItemStack stack = container.getItem(i);
            if (ItemStack.isSameItemSameComponents(stack, sample)) {
               int n = Math.min(amount, stack.getCount());
               stack.shrink(n);
               amount -= n;
               container.setChanged();
            }
         }
      }
   }

   private void starterKit(ServerPlayer p) {
      if (p.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)) > 0 || !this.data.kitted.add(id(p))) {
         return;
      }

      equip(p, EquipmentSlot.HEAD, this.enchanted(p, Items.DIAMOND_HELMET, Enchantments.PROTECTION, Enchantments.RESPIRATION,
         Enchantments.AQUA_AFFINITY, Enchantments.THORNS, Enchantments.UNBREAKING, Enchantments.MENDING));
      equip(p, EquipmentSlot.CHEST, this.enchanted(p, Items.DIAMOND_CHESTPLATE, Enchantments.PROTECTION, Enchantments.THORNS,
         Enchantments.UNBREAKING, Enchantments.MENDING));
      equip(p, EquipmentSlot.LEGS, this.enchanted(p, Items.DIAMOND_LEGGINGS, Enchantments.PROTECTION, Enchantments.SWIFT_SNEAK,
         Enchantments.THORNS, Enchantments.UNBREAKING, Enchantments.MENDING));
      equip(p, EquipmentSlot.FEET, this.enchanted(p, Items.DIAMOND_BOOTS, Enchantments.PROTECTION, Enchantments.FEATHER_FALLING,
         Enchantments.DEPTH_STRIDER, Enchantments.SOUL_SPEED, Enchantments.THORNS, Enchantments.UNBREAKING, Enchantments.MENDING));
      give(p, this.enchanted(p, Items.DIAMOND_SWORD, Enchantments.SHARPNESS, Enchantments.LOOTING, Enchantments.SWEEPING_EDGE,
         Enchantments.FIRE_ASPECT, Enchantments.KNOCKBACK, Enchantments.UNBREAKING, Enchantments.MENDING));
      give(p, this.enchanted(p, Items.DIAMOND_PICKAXE, Enchantments.EFFICIENCY, Enchantments.FORTUNE, Enchantments.UNBREAKING, Enchantments.MENDING));
      give(p, this.enchanted(p, Items.DIAMOND_AXE, Enchantments.EFFICIENCY, Enchantments.FORTUNE, Enchantments.SHARPNESS,
         Enchantments.UNBREAKING, Enchantments.MENDING));
      give(p, this.enchanted(p, Items.DIAMOND_SHOVEL, Enchantments.EFFICIENCY, Enchantments.FORTUNE, Enchantments.UNBREAKING, Enchantments.MENDING));
      give(p, this.enchanted(p, Items.DIAMOND_HOE, Enchantments.EFFICIENCY, Enchantments.FORTUNE, Enchantments.UNBREAKING, Enchantments.MENDING));
      this.save();
   }

   @SafeVarargs
   private final ItemStack enchanted(ServerPlayer p, Item item, ResourceKey<Enchantment>... enchantments) {
      ItemStack stack = new ItemStack(item);

      for (ResourceKey<Enchantment> enchantment : enchantments) {
         Holder<Enchantment> holder = p.level().registryAccess().lookupOrThrow(Registries.ENCHANTMENT).getOrThrow(enchantment);
         stack.enchant(holder, holder.value().getMaxLevel());
      }

      return stack;
   }

   private static void equip(ServerPlayer p, EquipmentSlot slot, ItemStack stack) {
      if (p.getItemBySlot(slot).isEmpty()) {
         p.setItemSlot(slot, stack);
      } else {
         give(p, stack);
      }
   }

   private static ItemStack icon(Item item, String name, String... lines) {
      ItemStack stack = new ItemStack(item);
      stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
      List<Component> lore = new ArrayList<>();

      for (String line : lines) {
         lore.add(Component.literal(line));
      }

      stack.set(DataComponents.LORE, new ItemLore(lore));
      return stack;
   }

   /** A chest screen used as buttons. Nothing in it can be taken out. */
   private class ShopMenu extends ChestMenu {
      private final ServerPlayer viewer;
      private final SimpleContainer screen;
      private final List<Integer> shown = new ArrayList<>();
      private int page;
      private int selected;
      private boolean materials;
      private int materialPage;

      ShopMenu(int containerId, Inventory inventory, ServerPlayer viewer) {
         this(containerId, inventory, viewer, new SimpleContainer(54));
      }

      private ShopMenu(int containerId, Inventory inventory, ServerPlayer viewer, SimpleContainer screen) {
         super(MenuType.GENERIC_9x6, containerId, inventory, screen, 6);
         this.viewer = viewer;
         this.screen = screen;
         this.draw();
      }

      private void showMaterials(int blueprintId) {
         this.selected = blueprintId;
         this.materials = true;
         this.materialPage = 0;
         this.draw();
      }

      private void drawMaterials(Blueprint bp) {
         List<Entry<Item, Integer>> list = new ArrayList<>(LegacySmp.materials(bp).entrySet());
         list.sort((a, b) -> b.getValue() - a.getValue());
         List<Container> sources = LegacySmp.this.sources(this.viewer);
         this.materialPage = Math.max(0, Math.min(this.materialPage, (list.size() - 1) / 45));
         int total = 0;
         int missing = 0;

         for (int i = 0; i < list.size(); i++) {
            Item item = list.get(i).getKey();
            int need = list.get(i).getValue();
            int have = count(sources, new ItemStack(item));
            int short_ = Math.max(0, need - have);
            total += need;
            missing += short_;
            int slot = i - this.materialPage * 45;
            if (slot >= 0 && slot < 45) {
               ItemStack sample = new ItemStack(item);
               int size = sample.getMaxStackSize();
               ItemStack entry = icon(item, sample.getHoverName().getString(), "Total: " + amountText(need, size),
                  "Missing: " + amountText(short_, size), "Available: " + have);
               entry.setCount(Math.min(need, size));
               this.screen.setItem(slot, entry);
            }
         }

         this.screen.setItem(45, icon(Items.ARROW, "Previous page"));
         this.screen.setItem(47, icon(Items.BARRIER, "Back"));
         this.screen.setItem(49, icon(Items.BOOK, bp.name, "Blocks in build: " + bp.parts.size(), "Items needed: " + total,
            "Missing: " + missing, "Material types: " + list.size()));
         this.screen.setItem(51, icon(Items.CLOCK, "Refresh"));
         this.screen.setItem(53, icon(Items.ARROW, "Next page"));
      }

      private void draw() {
         this.screen.clearContent();
         this.shown.clear();
         Blueprint bp = this.selected == 0 ? null : LegacySmp.this.blueprint(this.selected);
         if (bp == null) {
            this.selected = 0;
            List<Blueprint> all = LegacySmp.this.data.blueprints.stream().sorted((a, b) -> b.sales - a.sales).toList();
            this.page = Math.max(0, Math.min(this.page, (all.size() - 1) / 45));

            for (int i = this.page * 45; i < all.size() && this.shown.size() < 45; i++) {
               this.screen.setItem(this.shown.size(), this.card(all.get(i)));
               this.shown.add(all.get(i).id);
            }

            this.screen.setItem(45, icon(Items.ARROW, "Previous page"));
            this.screen.setItem(53, icon(Items.ARROW, "Next page"));
         } else if (this.materials) {
            this.drawMaterials(bp);
         } else {
            LegacySmp.this.chosen.put(id(this.viewer), bp.id);
            this.screen.setItem(4, this.card(bp));
            this.screen.setItem(19, owns(this.viewer, bp) ? icon(Items.EMERALD, "You own this")
               : icon(Items.EMERALD, "Buy", "Price: " + describe(LegacySmp.this.decode(bp.price))));
            this.screen.setItem(21, icon(Items.BOOK, "Materials", "Shows what you need"));
            this.screen.setItem(23, icon(Items.SPYGLASS, "Preview", "Shows where it will be built"));
            this.screen.setItem(25, icon(Items.COMPASS, "Rotate", "Now: " + LegacySmp.this.turns.getOrDefault(id(this.viewer), 0) * 90 + " degrees"));
            this.screen.setItem(31, icon(Items.BRICKS, "Build it here", "Uses your selected chests, then your inventory"));

            for (int star = 1; star <= 5; star++) {
               this.screen.setItem(37 + star, icon(Items.NETHER_STAR, "Rate " + "\u2605".repeat(star)));
            }

            this.screen.setItem(49, icon(Items.ARROW, "Back"));
         }
      }

      private ItemStack card(Blueprint bp) {
         Item item = bp.parts.isEmpty() ? Items.PAPER : stateOf(bp.parts.get(0)).getBlock().asItem();
         return icon(item, "#" + bp.id + " " + bp.name, "By " + bp.ownerName, "Price: " + describe(LegacySmp.this.decode(bp.price)),
            stars(bp), bp.sales + " sold, " + bp.parts.size() + " blocks", owns(this.viewer, bp) ? "Yours" : "Click to view");
      }

      @Override
      public void clicked(int slot, int button, ContainerInput input, Player player) {
         if (input == ContainerInput.PICKUP && slot >= 0 && slot < 54) {
            this.press(slot);
         }

         this.sendAllDataToRemote();
      }

      @Override
      public ItemStack quickMoveStack(Player player, int slot) {
         return ItemStack.EMPTY;
      }

      private void press(int slot) {
         if (this.selected == 0) {
            if (slot < this.shown.size()) {
               this.selected = this.shown.get(slot);
            } else if (slot == 45) {
               this.page--;
            } else if (slot == 53) {
               this.page++;
            }
         } else if (this.materials) {
            if (slot == 45) {
               this.materialPage--;
            } else if (slot == 53) {
               this.materialPage++;
            } else if (slot == 47) {
               this.materials = false;
            }
         } else if (slot == 21) {
            this.materials = true;
            this.materialPage = 0;
         } else if (slot == 49) {
            this.selected = 0;
         } else if (slot == 19) {
            LegacySmp.this.buyBlueprint(this.viewer, this.selected);
         } else if (slot == 25) {
            LegacySmp.this.rotate(this.viewer);
         } else if (slot >= 38 && slot <= 42) {
            LegacySmp.this.rate(this.viewer, this.selected, slot - 37);
         } else if (slot == 23 || slot == 31) {
            int blueprintId = this.selected;
            this.viewer.closeContainer();
            if (slot == 23) {
               LegacySmp.this.previewBlueprint(this.viewer, blueprintId);
            } else {
               LegacySmp.this.pasteBlueprint(this.viewer, blueprintId);
            }

            return;
         }

         this.draw();
      }
   }

   private static BlockState stateOf(LegacySmp.Part part) {
      return (BlockState)BlockState.CODEC.parse(JsonOps.INSTANCE, part.state).getOrThrow();
   }

   private static Map<Item, Integer> materials(LegacySmp.Blueprint bp) {
      Map<Item, Integer> needed = new LinkedHashMap<>();

      for (LegacySmp.Part part : bp.parts) {
         BlockState state = stateOf(part);
         boolean twoSlabs = state.hasProperty(BlockStateProperties.SLAB_TYPE) && state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE;
         needed.merge(state.getBlock().asItem(), twoSlabs ? 2 : 1, Integer::sum);
      }

      return needed;
   }

   private int blueprintInfo(ServerPlayer p, int blueprintId) {
      if (this.blueprint(blueprintId) == null) {
         return say(p, "No such blueprint.");
      }

      p.openMenu(new SimpleMenuProvider((containerId, inventory, player) -> {
         ShopMenu menu = new ShopMenu(containerId, inventory, p);
         menu.showMaterials(blueprintId);
         return menu;
      }, Component.literal("Material List")));
      return 1;
   }

   private static String amountText(int amount, int stack) {
      if (amount < stack) {
         return String.valueOf(amount);
      }

      return amount + " = " + amount / stack + " x " + stack + " + " + amount % stack;
   }

   private int buyBlueprint(ServerPlayer p, int blueprintId) {
      LegacySmp.Blueprint bp = this.blueprint(blueprintId);
      if (bp == null) {
         return say(p, "No such blueprint.");
      } else if (owns(p, bp)) {
         return say(p, "You already have it.");
      } else {
         ItemStack price = this.decode(bp.price);
         if (count(List.of(p.getInventory()), price) < price.getCount()) {
            return say(p, "You need " + describe(price) + ".");
         } else {
            take(List.of(p.getInventory()), price, price.getCount());
            bp.buyers.add(id(p));
            bp.sales++;
            this.deliver(bp.owner, price);
            this.save();
            return say(p, "Bought. Use /blueprint preview " + bp.id + " to see where it goes.");
         }
      }
   }

   private int previewBlueprint(ServerPlayer p, int blueprintId) {
      return this.showPreview(p, blueprintId, p.blockPosition().offset(1, 0, 1));
   }

   private int showPreview(ServerPlayer p, int blueprintId, BlockPos origin) {
      LegacySmp.Blueprint bp = this.blueprint(blueprintId);
      if (bp == null) {
         return say(p, "No such blueprint.");
      } else {
         this.hidePreview(p);
         this.chosen.put(id(p), blueprintId);
         List<Placement> layout = this.layout(p, bp, origin);
         ServerLevel level = p.level();
         List<Integer> ids = new ArrayList<>();
         boolean shell = layout.size() <= 1500;

         for (Placement placement : layout) {
            if (shell) {
               ids.add(ghost(p, level, placement.pos(), Blocks.GLASS.defaultBlockState(), 1.0F));
            }

            ids.add(ghost(p, level, placement.pos(), placement.state(), 0.45F));
         }

         this.previews.put(id(p), new Preview(blueprintId, ids, origin, level.dimension().toString()));
         return say(p, "Previewing " + bp.name + ". Paste with /blueprint paste " + bp.id + " or hide with /blueprint preview off.");
      }
   }

   private record Preview(int blueprintId, List<Integer> ids, BlockPos origin, String dimension) {
   }

   /** Sends a block display to one player only. It is never added to the world. */
   private static int ghost(ServerPlayer p, ServerLevel level, BlockPos pos, BlockState state, float scale) {
      Display.BlockDisplay display = new Display.BlockDisplay(EntityTypes.BLOCK_DISPLAY, level);
      ((BlockDisplayAccessor)display).legacySmp$setBlockState(state);
      float offset = (1.0F - scale) / 2.0F;
      ((DisplayAccessor)display).legacySmp$setTransformation(new Transformation(
         new Vector3f(offset, offset, offset), new Quaternionf(), new Vector3f(scale, scale, scale), new Quaternionf()));
      p.connection.send(new ClientboundAddEntityPacket(display.getId(), display.getUUID(),
         pos.getX(), pos.getY(), pos.getZ(), 0.0F, 0.0F, EntityTypes.BLOCK_DISPLAY, 0, Vec3.ZERO, 0.0));
      p.connection.send(new ClientboundSetEntityDataPacket(display.getId(), display.getEntityData().getNonDefaultValues()));
      return display.getId();
   }

   private void hidePreview(ServerPlayer p) {
      Preview preview = this.previews.remove(id(p));
      if (preview != null) {
         p.connection.send(new ClientboundRemoveEntitiesPacket(preview.ids().stream().mapToInt(Integer::intValue).toArray()));
      }
   }

   private int previewOff(ServerPlayer p) {
      this.hidePreview(p);
      return say(p, "Preview hidden.");
   }

   private static String toolType(ItemStack stack) {
      return ((CustomData)stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)).copyTag().getStringOr(TOOL, "");
   }

   private int giveTool(ServerPlayer p, Item item, String type, String name, String help) {
      Inventory inv = p.getInventory();

      for (int i = 0; i < inv.getContainerSize(); i++) {
         if (toolType(inv.getItem(i)).equals(type)) {
            return say(p, "You already have it. " + help);
         }
      }

      ItemStack stack = new ItemStack(item);
      stack.set(DataComponents.ITEM_NAME, Component.literal(name));
      CustomData.update(DataComponents.CUSTOM_DATA, stack, tag -> tag.putString(TOOL, type));
      give(p, stack);
      return say(p, help);
   }

   private int saveTool(ServerPlayer p) {
      return this.giveTool(p, Items.BLAZE_ROD, "save", "Blueprint Save Tool",
         "Left click a block for pos1, right click for pos2. Then hold the price and use /blueprint save <name>.");
   }

   private int loadTool(ServerPlayer p) {
      return this.giveTool(p, Items.BREEZE_ROD, "load", "Blueprint Load Tool",
         "Left click a block to switch blueprint, right click to place the preview.");
   }

   private void toolCorner(ServerPlayer p, Map<String, BlockPos> corners, int number, BlockPos pos) {
      if (!pos.equals(corners.put(id(p), pos.immutable()))) {
         say(p, "pos" + number + " set to " + pos.getX() + ", " + pos.getY() + ", " + pos.getZ());
      }
   }

   private void loadAt(ServerPlayer p, BlockPos origin) {
      Blueprint bp = this.blueprint(this.chosen.getOrDefault(id(p), 0));
      if (bp == null) {
         bp = this.data.blueprints.stream().filter(x -> owns(p, x)).findFirst().orElse(null);
      }

      if (bp == null) {
         say(p, "You have no blueprint yet. Pick one in /blueprint shop.");
      } else {
         this.showPreview(p, bp.id, origin);
      }
   }

   private void nextBlueprint(ServerPlayer p) {
      List<Blueprint> mine = this.data.blueprints.stream().filter(x -> owns(p, x)).toList();
      if (mine.isEmpty()) {
         say(p, "You have no blueprint yet. Pick one in /blueprint shop.");
         return;
      }

      int current = this.chosen.getOrDefault(id(p), 0);
      int index = 0;

      for (int i = 0; i < mine.size(); i++) {
         if (mine.get(i).id == current) {
            index = (i + 1) % mine.size();
         }
      }

      Blueprint bp = mine.get(index);
      if (bp.id != current) {
         this.chosen.put(id(p), bp.id);
         say(p, "Selected #" + bp.id + " " + bp.name);
      }
   }

   private int pasteBlueprint(ServerPlayer p, int blueprintId) {
      LegacySmp.Blueprint bp = this.blueprint(blueprintId);
      if (bp == null) {
         return say(p, "No such blueprint.");
      } else if (!owns(p, bp)) {
         return say(p, "Buy it first with /blueprint buy " + bp.id);
      } else if (!p.getAbilities().mayBuild) {
         return say(p, "You cannot build here.");
      } else {
         ServerLevel level = p.level();
         Preview preview = this.previews.get(id(p));
         BlockPos origin = p.blockPosition().offset(1, 0, 1);
         if (preview != null && preview.blueprintId() == blueprintId && preview.dimension().equals(level.dimension().toString())) {
            origin = preview.origin();
            if (origin.distSqr(p.blockPosition()) > 4096.0) {
               return say(p, "Get within 64 blocks of the preview, or use /blueprint preview off.");
            }
         }

         List<Placement> layout = this.layout(p, bp, origin);

         for (Placement placement : layout) {
            if (!level.hasChunkAt(placement.pos()) || !level.getBlockState(placement.pos()).canBeReplaced()) {
               return say(p, "Something is in the way. Find a clear spot.");
            }
         }

         Map<Item, Integer> needed = materials(bp);
         List<Container> sources = this.sources(p);

         for (Entry<Item, Integer> entry : needed.entrySet()) {
            if (count(sources, new ItemStack(entry.getKey())) < entry.getValue()) {
               return say(p, "Not enough materials. Open /blueprint info " + bp.id);
            }
         }

         this.hidePreview(p);
         needed.forEach((item, amount) -> take(sources, new ItemStack(item), amount));

         for (Placement placement : layout) {
            level.setBlock(placement.pos(), placement.state(), 18);
            this.data.placed.remove(key(level, placement.pos()));
         }

         this.save();
         return say(p, "Built " + bp.name + ".");
      }
   }

   private int removeBlueprint(ServerPlayer p, int blueprintId) {
      LegacySmp.Blueprint bp = this.blueprint(blueprintId);
      if (bp != null && bp.owner.equals(id(p))) {
         this.data.blueprints.remove(bp);
         this.save();
         return say(p, "Removed from the shop.");
      } else {
         return say(p, "That is not your blueprint.");
      }
   }

   private static ServerPlayer player(CommandSourceStack source) throws CommandSyntaxException {
      return source.getPlayerOrException();
   }

   private static String id(ServerPlayer p) {
      return p.getUUID().toString();
   }

   private static int say(ServerPlayer p, String text) {
      p.sendSystemMessage(Component.literal(text));
      return 1;
   }

   private static String describe(ItemStack s) {
      return s.getCount() + " " + s.getHoverName().getString();
   }

   private static void addLore(ItemStack stack, String text) {
      ItemLore lore = (ItemLore)stack.getOrDefault(DataComponents.LORE, ItemLore.EMPTY);
      if (lore.lines().size() < 8) {
         stack.set(DataComponents.LORE, lore.withLineAdded(Component.literal(text)));
      }
   }

   private static void give(ServerPlayer p, ItemStack stack) {
      if (!stack.isEmpty()) {
         p.getInventory().placeItemBackInInventory(stack, Prediction.SERVER_ONLY);
      }
   }

   private void deliver(String owner, ItemStack stack) {
      ServerPlayer p = this.server.getPlayerList().getPlayer(UUID.fromString(owner));
      if (p != null) {
         give(p, stack);
      } else {
         this.data.waiting.computeIfAbsent(owner, k -> new ArrayList<>()).add(this.encode(stack));
      }
   }

   private JsonElement encode(ItemStack stack) {
      return (JsonElement)ItemStack.CODEC.encodeStart(this.server.registryAccess().createSerializationContext(JsonOps.INSTANCE), stack).getOrThrow();
   }

   private ItemStack decode(JsonElement json) {
      return (ItemStack)ItemStack.CODEC.parse(this.server.registryAccess().createSerializationContext(JsonOps.INSTANCE), json).getOrThrow();
   }

   private void record(String text) {
      this.data.history.add(LocalDate.now() + "\n\n" + text);
      this.save();
   }

   private void touch(ServerPlayer p) {
      LegacySmp.Claim c = this.data.claims.get(id(p));
      if (c != null) {
         c.lastSeen = System.currentTimeMillis();
         this.save();
      }
   }

   private void load(MinecraftServer s) {
      this.server = s;
      this.file = s.getWorldPath(LevelResource.ROOT).resolve("legacy_smp.json");

      try {
         this.data = Files.exists(this.file) ? (LegacySmp.Data)this.gson.fromJson(Files.readString(this.file), LegacySmp.Data.class) : new LegacySmp.Data();
      } catch (IOException var3) {
         throw new RuntimeException("Could not read " + this.file, var3);
      }
   }

   private void save() {
      try {
         Path tmp = this.file.resolveSibling("legacy_smp.json.tmp");
         Files.writeString(tmp, this.gson.toJson(this.data));
         Files.move(tmp, this.file, StandardCopyOption.REPLACE_EXISTING);
         this.dirty = false;
      } catch (IOException var2) {
         throw new RuntimeException("Could not save " + this.file, var2);
      }
   }

   static class Blueprint {
      int id;
      int sales;
      String owner;
      String ownerName;
      String name;
      JsonElement price;
      List<LegacySmp.Part> parts = new ArrayList<>();
      Set<String> buyers = new HashSet<>();
      Map<String, Integer> ratings = new HashMap<>();
   }

   static class Claim {
      String dimension;
      int x;
      int y;
      int z;
      long lastSeen;
   }

   static class Data {
      List<LegacySmp.Blueprint> blueprints = new ArrayList<>();
      int nextId = 1;
      List<LegacySmp.Quest> quests = new ArrayList<>();
      List<LegacySmp.Parcel> parcels = new ArrayList<>();
      List<String> history = new ArrayList<>();
      Set<String> names = new HashSet<>();
      Map<String, LegacySmp.Claim> claims = new HashMap<>();
      Map<String, List<JsonElement>> waiting = new HashMap<>();
      Map<String, String> placed = new HashMap<>();
      Set<String> kitted = new HashSet<>();
   }

   static class Parcel {
      int id;
      String from;
      String fromName;
      String to;
      String toName;
      String courier;
      JsonElement item;
      JsonElement pay;
   }

   static class Part {
      int x;
      int y;
      int z;
      JsonElement state;
   }

   static class Quest {
      int id;
      String owner;
      String ownerName;
      JsonElement reward;
      JsonElement wanted;
   }
}
