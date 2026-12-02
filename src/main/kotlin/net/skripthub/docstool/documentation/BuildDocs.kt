package net.skripthub.docstool.documentation

import ch.njol.skript.Skript
import ch.njol.skript.classes.ClassInfo
import ch.njol.skript.lang.SkriptEventInfo
import ch.njol.skript.lang.SyntaxElementInfo
import ch.njol.skript.lang.function.Functions
import ch.njol.skript.log.SkriptLogger
import ch.njol.skript.registrations.Classes
import net.skripthub.docstool.modals.AddonData
import net.skripthub.docstool.modals.AddonMetadata
import net.skripthub.docstool.modals.SyntaxData
import org.bukkit.Bukkit
import org.bukkit.ChatColor
import org.bukkit.command.CommandSender
import org.bukkit.plugin.Plugin
import org.bukkit.plugin.java.JavaPlugin
import org.skriptlang.skript.bukkit.lang.eventvalue.EventValueRegistry
import org.skriptlang.skript.docs.Origin
import org.skriptlang.skript.common.function.DefaultFunction
import ch.njol.skript.lang.function.Function as SkriptFunction
import java.io.*


class BuildDocs(private val instance: JavaPlugin, private val sender: CommandSender?) : Runnable{

    private var addonsByPackage: HashMap<String, AddonData> = hashMapOf()
    private var addonsByOriginName: HashMap<String, AddonData> = hashMapOf()

    // Skript has multiple internal class packages such as ch.njol.skript and org.skriptlang.skript.
    // Since we base the package mapping based off of the entry class, which for Skript lives in the
    // ch.njol.skript package, we don't and can't know about org.skriptlang.skript.
    // packageRemaps is a hard coded map of known internal packages so we are always mapping back
    // to the right addon.
    private var packageRemaps: HashMap<String, String> = hashMapOf(
        "org.skriptlang.skript" to "ch.njol.skript"
    )

    private val skrAddonNames: MutableSet<String> = mutableSetOf()
    private val skrAddonPackages: MutableSet<String> = mutableSetOf()

    private val unattributedSyntax: MutableList<String> = mutableListOf()

    private val skriptOriginName: String = Skript.instance().name()

    private val fileType: FileType = JsonFile(false)

    fun load() {
        Bukkit.getScheduler().runTaskLaterAsynchronously(instance, this, 10L)
    }

    override fun run() {
        if (Skript.isAcceptRegistrations())
            return

        val skriptData = AddonData("Skript", AddonMetadata(Skript.getVersion().toString()))
        addonsByPackage[Skript::class.java.`package`.name] = skriptData
        addonsByOriginName[skriptOriginName] = skriptData

        for (addon in Skript.getAddons()) {
            val packageName = addon.plugin.javaClass.`package`.name

            // Addons that use SKR have their own wrapper classes, documentation abstractions and documentation generators
            // that need to be invoked here. These addons are then skipped when we process remaining addons/syntax elements
            // that don't use the SKR wrapper.
            try {
                // Check to see if this addon is using SKR by trying to find it's shaded "Registration" class
                val fields = addon.plugin.javaClass.declaredFields
                val skrRegistrationField = fields.firstOrNull { it.type.name == "$packageName.skr.Registration" }

                if (skrRegistrationField != null)
                {
                    // This addon probably uses SKR, now try to get to the shaded JsonDocGenerator and Registration
                    // classes so we can invoke generateDocs to build the json docs using SKR.
                    val addonPluginLoader = addon.plugin.javaClass.classLoader
                    val jsonDocGeneratorShadedClass = Class.forName("$packageName.skr.JsonDocGenerator", true, addonPluginLoader)
                    val registrationShadedClass = Class.forName("$packageName.skr.Registration", true, addonPluginLoader)

                    val addonJsonDocGeneratorConstructor = jsonDocGeneratorShadedClass.getDeclaredConstructor(Plugin::class.java, registrationShadedClass)

                    skrRegistrationField.isAccessible = true
                    val addonsSkrRegistration = skrRegistrationField.get(addon.plugin)

                    val localJsonDocGeneratorInstance = addonJsonDocGeneratorConstructor.newInstance(addon.plugin, addonsSkrRegistration)
                    val generateDocsMethod = localJsonDocGeneratorInstance.javaClass.getDeclaredMethod("generateDocs")

                    sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                            + ChatColor.RESET + "] " + ChatColor.GOLD + addon.name + " will use SKR to generate docs")

                    generateDocsMethod.invoke(localJsonDocGeneratorInstance);

                    sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                            + ChatColor.RESET + "] " + ChatColor.GREEN + "Completed SKR Docs Generation for " + addon.name)

                    sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                            + ChatColor.RESET + "] " + ChatColor.GREEN + "SKR Docs for ${addon.name} live at plugins/${addon.name}/json-docs.json")

                    skrAddonNames.add(addon.name())
                    skrAddonPackages.add(packageName)

                    continue;
                }
            } catch (e: Exception) {
                // no-op
            }

            // Uses normal Skript docs
            val addonData = AddonData(
                addon.name, AddonMetadata(addon.version.toString())
            )

            addonsByPackage[packageName] = addonData
            addonsByOriginName[addon.name()] = addonData
        }

        // Events
        val eventValueRegistry = Skript.instance().registry(EventValueRegistry::class.java)
        val eventValueRegistryElements = eventValueRegistry.elements()
        for (eventInfoClassUnsafe in Skript.getEvents()){
            val eventInfoClass = eventInfoClassUnsafe as SkriptEventInfo<*>
            val addonEvents = tryToGetAddon(eventInfoClass, "Event")?.events ?: continue
            addSyntax(addonEvents, GenerateSyntax.generateSyntaxFromEvent(eventInfoClass, eventValueRegistryElements, sender))
        }

        // Conditions
        for (syntaxElementInfo in Skript.getConditions()) {
            val addonConditions = tryToGetAddon(syntaxElementInfo, "Condition")?.conditions ?: continue
            addSyntax(addonConditions, GenerateSyntax.generateSyntaxFromSyntaxElementInfo(syntaxElementInfo, sender))
        }

        // Effects
        for (syntaxElementInfo in Skript.getEffects()) {
            val addonEffects = tryToGetAddon(syntaxElementInfo, "Effect")?.effects ?: continue
            addSyntax(addonEffects, GenerateSyntax.generateSyntaxFromSyntaxElementInfo(syntaxElementInfo, sender))
        }

        // Expressions
        // A LogHandler for expressions since it catch the changers, which can throw errors in console
        // such as "Expression X can only be used in event Y"
        val log = SkriptLogger.startParseLogHandler()
        for (info in Skript.getExpressions()) {
            val addonExpressions = tryToGetAddon(info, "Expression")?.expressions ?: continue
            addSyntax(addonExpressions, GenerateSyntax.generateSyntaxFromExpression(info, sender))
        }
        log.clear()
        log.stop()

        // Types
        for (syntaxElementInfo in Classes.getClassInfos()) {
            val addonTypes = getAddon(syntaxElementInfo)?.types
            if (addonTypes == null) {
                recordUnattributedSyntax("Type", syntaxElementInfo.codeName, null, syntaxElementInfo.c)
                continue
            }
            addSyntax(addonTypes, GenerateSyntax.generateSyntaxFromClassInfo(syntaxElementInfo))
        }

        // Functions
        for (info in Functions.getFunctions()) {
            val addonFunctions = getAddon(info)?.functions
            if (addonFunctions == null) {
                recordUnattributedSyntax("Function", info.name, (info as? DefaultFunction<*>)?.source()?.name(), info.javaClass)
                continue
            }
            addSyntax(addonFunctions, GenerateSyntax.generateSyntaxFromFunctionInfo(info))
        }

        // Sections
        for (syntaxElementInfo in Skript.getSections()) {
            val addonSections = tryToGetAddon(syntaxElementInfo, "Section")?.sections ?: continue
            addSyntax(addonSections, GenerateSyntax.generateSyntaxFromSyntaxElementInfo(syntaxElementInfo, sender))
        }

        // Structures
        for (syntaxElementInfo in Skript.getStructures()) {
            val addonStructures = tryToGetAddon(syntaxElementInfo, "Structure")?.structures ?: continue
            addSyntax(addonStructures, GenerateSyntax.generateSyntaxFromSyntaxElementInfo(syntaxElementInfo, sender))
        }

        // Error Check Each Addon! (No id collisions)
        for (addon in addonsByPackage.keys){
            val addonInfo = addonsByPackage[addon] ?: continue
            val idSet : MutableSet<String> = mutableSetOf()
            // Get results from test and attempt merge
            attemptIDMerge(addonInfo.events, idCollisionTest(idSet, addonInfo.events, addon))
            attemptIDMerge(addonInfo.conditions, idCollisionTest(idSet, addonInfo.conditions, addon))
            attemptIDMerge(addonInfo.effects, idCollisionTest(idSet, addonInfo.effects, addon))
            attemptIDMerge(addonInfo.expressions, idCollisionTest(idSet, addonInfo.expressions, addon))
            attemptIDMerge(addonInfo.types, idCollisionTest(idSet, addonInfo.types, addon))
            attemptIDMerge(addonInfo.functions, idCollisionTest(idSet, addonInfo.functions, addon))
            attemptIDMerge(addonInfo.sections, idCollisionTest(idSet, addonInfo.sections, addon))
            attemptIDMerge(addonInfo.structures, idCollisionTest(idSet, addonInfo.structures, addon))
        }

        // Write to JSON
        // Before, lets delete old files...
        val docsDir = File(instance.dataFolder, "documentation/")
        if (docsDir.exists()) {
            val files = docsDir.listFiles()
            if (files != null)
                for (f in files)
                    f.delete()
        } else
            docsDir.mkdirs()
        // Done, now let's write them all into files
        for (addon in addonsByPackage.values) {
            addon.sortLists()
            val file = File(docsDir, "${addon.name}.${fileType.extension}")
            if (!file.exists()) {
                file.parentFile.mkdirs()
                try {
                    file.createNewFile()
                } catch (ignored: IOException) {}
            }
            try {
                BufferedWriter(OutputStreamWriter(FileOutputStream(file), "UTF-8")).use { writer -> fileType.write(writer, addon) }
            } catch (io: IOException) {
                io.printStackTrace()
            }
        }

        printAllUnattributedSyntax()

        sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                + ChatColor.RESET + "] " + ChatColor.GREEN + "Docs have been generated!")

    }

    private fun idCollisionTest(idSet: MutableSet<String>, listOfSyntaxData: MutableList<SyntaxData>, addon: String): MutableList<String>{
        val idCollisions = mutableListOf<String>()
        for (syntax in listOfSyntaxData){
            val id = syntax.id ?: continue
            val result = idSet.add(id)
            if (!result){
                // PANIC!!! ID COLLISION!!!!
                idCollisionErrorMessage(addon, id)
                idCollisions.add(id)
            }
        }
        return idCollisions
    }

    private fun attemptIDMerge(listOfSyntaxData: MutableList<SyntaxData>, ids: MutableList<String>) {
        // Only merge from like Syntax Types
        for(id in ids){
            attemptTypeMerge(listOfSyntaxData, id)
        }
    }

    private fun attemptTypeMerge(listOfSyntaxData: MutableList<SyntaxData>, id: String) {
        // Message attempting merge
        sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                + ChatColor.RESET + "] " + ChatColor.GREEN + "Attempting merge of $id")
        val idCollisionList: ArrayList<SyntaxData> = ArrayList()
        val iterator = listOfSyntaxData.listIterator()
        while (iterator.hasNext()) {
            val syntax = iterator.next()
            val syntaxId = syntax.id ?: continue
            if(id == syntaxId){
                idCollisionList.add(syntax)
                iterator.remove()
            }
        }
        // No collision, might be a different syntax type
        if(idCollisionList.size < 2){
            listOfSyntaxData.addAll(idCollisionList)
            sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                    + ChatColor.RESET + "] " + ChatColor.GOLD + "Merge of $id unsuccessful, conflict might be "
                    + "between two different syntax types or it might have already been resolved")
            return
        }
        // Use first instance as a template and try to merge into first instance
        val firstInstance = idCollisionList[0]
        var repairedCount = 0
        for (i in 1 until idCollisionList.size){
            val syntaxToMerge = idCollisionList[i]
            val syntaxToMergeDesc = firstInstance.description
            if (syntaxToMergeDesc != null && syntaxToMerge.description != null && syntaxToMerge.patterns != null) {
                if(syntaxToMerge.name == firstInstance.name
                        && syntaxToMerge.description!!.contentEquals(syntaxToMergeDesc.clone())){
                    // Match found, add to firstInstance
                    firstInstance.patterns = firstInstance.patterns?.plus(syntaxToMerge.patterns!!)
                    repairedCount += 1
                    continue
                }
            }
            // Failed add back to master list
            listOfSyntaxData.add(syntaxToMerge)
        }
        // Add first instance back to list
        listOfSyntaxData.add(firstInstance)

        if(repairedCount > 0){
            sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                    + ChatColor.RESET + "] " + ChatColor.GREEN + "Merged ${repairedCount + 1} out of ${idCollisionList.size} "
                    + "instances of $id")
            return
        }
        sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                + ChatColor.RESET + "] " + ChatColor.RED + "Unable to merge ${idCollisionList.size} "
                + "instances of $id")
    }

    private fun idCollisionErrorMessage(addon: String, id: String){
        sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                + ChatColor.RESET + "] " + ChatColor.RED + "ID COLLISION DETECTED!\n" +
                "Plugin: $addon\nMultiple syntax elements with the same id: $id")
    }

    private fun addSyntax(list: MutableList<SyntaxData>, syntax: SyntaxData?) {
        if (syntax == null) {
            return
        }
        if (syntax.name.isNullOrEmpty()) {
            return
        }
        if (syntax.patterns.isNullOrEmpty()) {
            return
        }
        list.add(syntax)
    }

    private fun getAddon(function: SkriptFunction<*>): AddonData? {
        // DefaultFunctions are all instances of Skript's DefaultFunctionImpl, but they record the addon that built them.
        if (function is DefaultFunction<*>) {
            return addonsByOriginName[function.source().name()]
        }
        // JavaFunction and SimpleJavaFunction are abstract, so every JavaFunction is a subclass declared by the
        // registering addon.
        return getAddon(function.javaClass)
    }

    private fun getAddon(info: ClassInfo<*>): AddonData? {
        val skriptAddonData = addonsByOriginName[skriptOriginName]
        // Get a types parser, serializer and changer class
        val handlers = listOfNotNull<Class<*>>(info.parser?.javaClass, info.serializer?.javaClass, info.changer?.javaClass)

        // Addons often use Skript's helpers (EnumClassInfo, EnumParser, EnumSerializer, ...), so a single class that resolves
        // to Skript doesn't mean the Type is part of Skript. Instead look through the parser, serializer, changer and 
        // ClassInfo (both the class the type represents "info.c" and the class of info itself) to find the first item
        // that doesn't belong to Skript.

        var mightBePartOfSkript = false
        for (candidate in handlers + listOf(info.javaClass, info.c)) {
            val addon = getAddon(candidate) ?: continue
            if (addon !== skriptAddonData) {
                return addon
            }

            // info.javaClass is ClassInfo or one of Skript's subclasses for almost every type, so it's not a good signal.
            if (candidate != info.javaClass) {
                mightBePartOfSkript = true
            }
        }

        // Types with no handlers are attributed to Skript.
        if (mightBePartOfSkript || handlers.isEmpty()) {
            return skriptAddonData
        }

        return null
    }

    private fun tryToGetAddon(info: SyntaxElementInfo<*>, syntaxType: String): AddonData? {
        val addon = getAddon(info)
        if (addon == null) {
            val syntaxName = if (info is SkriptEventInfo<*>) info.name else info.getElementClass().simpleName
            recordUnattributedSyntax(syntaxType, syntaxName, getOriginName(info), info.getElementClass())
        }
        return addon
    }

    private fun recordUnattributedSyntax(syntaxType: String, syntaxName: String, originName: String?, source: Class<*>) {
        // SKR addons are documented separately, so skip their syntax.
        if (originName != null && originName in skrAddonNames)
            return
        if (skrAddonPackages.any { source.name.startsWith(it) })
            return
        unattributedSyntax.add("$syntaxType '$syntaxName' (${source.name}, origin: ${originName ?: "unknown"})")
    }

    private fun printAllUnattributedSyntax() {
        if (unattributedSyntax.isEmpty())
            return
        sender?.sendMessage("[" + ChatColor.DARK_AQUA + "Skript Hub Docs Tool"
                + ChatColor.RESET + "] " + ChatColor.GOLD + "${unattributedSyntax.size} syntax element(s) could not be "
                + "matched to an addon and were left out:")
        for (entry in unattributedSyntax) {
            sender?.sendMessage(ChatColor.GOLD.toString() + " - " + entry)
        }
    }

    private fun getOriginName(info: SyntaxElementInfo<*>): String? {
        return (info.origin() as? Origin.AddonOrigin)?.name()
    }

    private fun getAddon(skriptEventInfo: SyntaxElementInfo<*>): AddonData? {
        val originName = getOriginName(skriptEventInfo)

        // Origin name is the most accurate way to identify the providing addon outside Skript. However, Skript
        // will assign syntax registered with an unknown origin to Skript, which means we need to do the additional
        // checks below before confirming it belongs to Skript and not another addon.
        if (originName != null && originName != skriptOriginName) {
            val addonByOrigin = addonsByOriginName[originName]
            if (addonByOrigin != null) {
                return addonByOrigin
            }
        }

        var name = skriptEventInfo.getElementClass().`package`.name

        if (name == "ch.njol.skript.lang.util") {
            // Syntax was registered with a shared class such as SimpleEvent, so the syntax element class can't tell us
            // which addon this belongs to. With a Skript origin there is nothing more specific to go on.
            if (originName == skriptOriginName) {
                return addonsByOriginName[skriptOriginName]
            }

            // Fallback for Skript versions without origins, where originClassPath is the registering class
            name = skriptEventInfo.originClassPath
        }

        // Check to see if we need to remap the package to the addon root package.
        val mappedPackageNode = packageRemaps.entries.firstOrNull { name.startsWith(it.key) }
        if (mappedPackageNode != null) {
            name = mappedPackageNode.value
        }

        // If null, bail and throw error
        return addonsByPackage.entries
                .firstOrNull { name.startsWith(it.key) }
                ?.value
    }

    private fun getAddon(classObj: Class<*>): AddonData? {
        var name = classObj.packageName
        // If null, bail and throw error

        // Check to see if we need to remap the package to the addon root package.
        val mappedPackageNode = packageRemaps.entries.firstOrNull { name.startsWith(it.key) }
        if (mappedPackageNode != null) {
            name = mappedPackageNode.value
        }

        return addonsByPackage.entries
                .firstOrNull { name.startsWith(it.key) }
                ?.value
    }
}
