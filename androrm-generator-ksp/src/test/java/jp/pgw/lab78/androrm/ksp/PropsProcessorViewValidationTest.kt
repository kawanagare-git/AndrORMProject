package jp.pgw.lab78.androrm.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.*
import jp.pgw.lab78.androrm.common.EntityConstants.DMLInterfaceEnum
import jp.pgw.lab78.androrm.common.annotation.ColumnProjection
import jp.pgw.lab78.androrm.common.annotation.EntityPackageInfo
import jp.pgw.lab78.androrm.common.annotation.FunctionProjection
import jp.pgw.lab78.androrm.common.annotation.Projection
import jp.pgw.lab78.androrm.common.annotation.Projections
import jp.pgw.lab78.androrm.common.database.annotation.Function
import jp.pgw.lab78.androrm.common.database.annotation.Table
import jp.pgw.lab78.androrm.common.database.annotation.View
import jp.pgw.lab78.androrm.common.dml.interfaces.ViewDefinitionEntity
import jp.pgw.lab78.androrm.ksp.testsupport.KspSymbolMockFactory
import org.junit.jupiter.api.*
import org.junit.jupiter.api.Assertions.assertDoesNotThrow
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.io.TempDir
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import org.junit.jupiter.params.provider.NullAndEmptySource
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.*
import java.io.ByteArrayOutputStream
import java.nio.file.Files
import java.nio.file.Path

/** PropsProcessorの入口からVIEW定義検証を実行するテスト。 */
@TestMethodOrder(MethodOrderer.OrderAnnotation::class)
class PropsProcessorViewValidationTest {
    private val environment = mock<SymbolProcessorEnvironment>()
    private val processor by lazy { PropsProcessorProvider().create(environment) }
    private lateinit var resolver: Resolver
    private lateinit var logger: KSPLogger
    private lateinit var codeGenerator: CodeGenerator

    /** 各テストでKSPロガーとProcessor入口を初期化する。 */
    @BeforeEach
    fun setUp() {
        logger = mock()
        codeGenerator = mock()
        whenever(environment.logger).thenReturn(logger)
        whenever(environment.codeGenerator).thenReturn(codeGenerator)
        whenever(environment.options).thenReturn(emptyMap())
        whenever(codeGenerator.createNewFile(any(), any(), any(), any())).thenAnswer { ByteArrayOutputStream() }
        resolver = mock()
    }

    /** テスト間で出力先を共有しないように、KSPの終了処理を実行する。 */
    @AfterEach
    fun tearDown() {
        processor.finish()
    }

    /** @Tableと@Viewの併用をProcessor入口で拒否する。 */
    @Test
    @Order(1)
    fun tableAndViewAreRejectedByProcessor() {
        assertRejected(classDeclaration(extraAnnotations = listOf(annotation("Table", Table::class.qualifiedName!!))))
    }

    /** View定義元プロパティの@FunctionをProcessor入口で拒否する。 */
    @Test
    @Order(2)
    fun sourceFunctionIsRejectedByProcessor() {
        val property = KspSymbolMockFactory.propertyDeclarationOf(
            propertyName = "name",
            columnAnnotation = annotation("Function", Function::class.qualifiedName!!),
        )
        assertRejected(classDeclaration(properties = listOf(property)))
    }

    /** FunctionProjectionをProcessor入口で拒否する。 */
    @Test
    @Order(3)
    fun functionProjectionIsRejectedByProcessor() {
        assertRejected(
            classDeclaration(
                projectionFunctions = listOf(functionProjection()),
            ),
        )
    }

    /** View定義元の@Column(hideFromSelect=true)を拒否する。 */
    @Test
    @Order(4)
    fun sourceHiddenColumnIsRejectedByProcessor() {
        val property = KspSymbolMockFactory.propertyDeclarationOf(
            propertyName = "name",
            columnAnnotation = KspSymbolMockFactory.columnAnnotationOf(hideFromSelect = true),
        )
        assertRejected(classDeclaration(properties = listOf(property)))
    }

    /** ColumnProjectionのhideFromSelect=trueを拒否する。 */
    @Test
    @Order(5)
    fun hiddenColumnProjectionIsRejectedByProcessor() {
        assertRejected(
            classDeclaration(
                projectionProperties = listOf(columnProjection(hideFromSelect = true)),
            ),
        )
    }

    /** SELECTとNOT_USE以外の共通Interfaceをすべて拒否する。 */
    @ParameterizedTest
    @EnumSource(
        value = DMLInterfaceEnum::class,
        names = ["INSERT", "UPDATE", "DELETE", "UPSERT", "ABSERT"],
    )
    @Order(6)
    fun unsupportedCommonInterfaceIsRejected(interfaceType: DMLInterfaceEnum) {
        assertRejected(classDeclaration(andrOrmSubPackages = listOf(interfaceType)))
    }

    /** SELECT Projectionが存在しない定義を拒否する。 */
    @Test
    @Order(7)
    fun noSelectProjectionIsRejected() {
        assertRejected(classDeclaration(andrOrmSubPackages = listOf(DMLInterfaceEnum.NOT_USE)))
    }

    /** View本体の実効物理名重複をProcessor入口で拒否する。 */
    @Test
    @Order(8)
    fun duplicateExplicitPhysicalNamesAreRejected() {
        val properties = listOf(
            KspSymbolMockFactory.propertyDeclarationOf(
                "first",
                columnAnnotation = KspSymbolMockFactory.columnAnnotationOf(name = "EMPLOYEE_ID"),
            ),
            KspSymbolMockFactory.propertyDeclarationOf(
                "second",
                columnAnnotation = KspSymbolMockFactory.columnAnnotationOf(name = "employee_id"),
            ),
        )
        assertRejected(classDeclaration(properties = properties))
    }

    /** implicit snake_caseと明示@Column.nameの重複をProcessor入口で拒否する。 */
    @Test
    @Order(9)
    fun duplicateImplicitAndExplicitPhysicalNamesAreRejected() {
        val properties = listOf(
            KspSymbolMockFactory.propertyDeclarationOf("employeeId"),
            KspSymbolMockFactory.propertyDeclarationOf(
                "other",
                columnAnnotation = KspSymbolMockFactory.columnAnnotationOf(name = "EMPLOYEE_ID"),
            ),
        )
        assertRejected(classDeclaration(properties = properties))
    }

    /** SELECT Projectionだけなら検証を通過することを確認する。 */
    @Test
    @Order(10)
    fun selectProjectionIsAcceptedByValidation() {
        assertDoesNotThrow {
            invokeProcessor(classDeclaration(andrOrmSubPackages = listOf(DMLInterfaceEnum.SELECT)))
        }
        verify(logger, never()).error(any(), anyOrNull())
    }

    /** SELECTとNOT_USEの組合せを検証対象として受け入れる。 */
    @Test
    @Order(11)
    fun selectAndNotUseProjectionsAreAcceptedByValidation() {
        assertDoesNotThrow {
            invokeProcessor(
                classDeclaration(
                    andrOrmSubPackages = listOf(DMLInterfaceEnum.SELECT),
                    additionalProjectionInterfaces = listOf(DMLInterfaceEnum.NOT_USE),
                ),
            )
        }
        verify(logger, never()).error(any(), anyOrNull())
    }

    /** 複数Projectionが同一View列を参照しても受け入れる。 */
    @Test
    @Order(12)
    fun repeatedProjectionColumnIsAcceptedByValidation() {
        assertDoesNotThrow {
            invokeProcessor(
                classDeclaration(
                    andrOrmSubPackages = listOf(DMLInterfaceEnum.SELECT),
                    additionalProjectionInterfaces = listOf(DMLInterfaceEnum.SELECT),
                ),
            )
        }
        verify(logger, never()).error(any(), anyOrNull())
    }

    /** 同一VIEWの各生成先に、宣言元とパッケージ指定を登録する。 */
    @Test
    @Order(13)
    fun eachProjectionTracksSourceAndPackageInfo() {
        val source = sourceFile("SampleView.kt")
        val info = packageInfoFile()
        val view = classDeclaration(additionalProjectionInterfaces = listOf(DMLInterfaceEnum.NOT_USE))
        whenever(view.containingFile).thenReturn(source)

        invokeProcessor(view, listOf(info))

        val dependencies = argumentCaptor<Dependencies>()
        val packages = argumentCaptor<String>()
        verify(codeGenerator, times(2)).createNewFile(dependencies.capture(), packages.capture(), any(), any())
        assertEquals(listOf("sample.read", "sample"), packages.allValues)
        dependencies.allValues.forEach {
            assertTrue(it.aggregating)
            assertEquals(listOf(source, info), it.originatingFiles)
        }
        verify(resolver).getSymbolsWithAnnotation(EntityPackageInfo::class.qualifiedName!!, false)
    }

    /** パッケージ指定が後から追加された場合も再生成の対象にする。 */
    @Test
    @Order(14)
    fun missingPackageInfoStillTracksFutureAdditions() {
        val source = sourceFile("SampleView.kt")
        val view = classDeclaration()
        whenever(view.containingFile).thenReturn(source)

        invokeProcessor(view)

        val dependencies = singleOutputDependencies()
        assertTrue(dependencies.aggregating)
        assertEquals(listOf(source), dependencies.originatingFiles)
    }

    /** 同じファイルにパッケージ指定と宣言がある場合は一度だけ登録する。 */
    @Test
    @Order(15)
    fun sameFileIsRegisteredOnce() {
        val source = packageInfoFile()
        val view = classDeclaration()
        whenever(view.containingFile).thenReturn(source)

        invokeProcessor(view, listOf(source))

        assertEquals(listOf(source), singleOutputDependencies().originatingFiles)
    }

    /** 宣言元が特定できない場合は全入力に関連付ける。 */
    @Test
    @Order(16)
    fun unknownSourceTracksAllFiles() {
        val view = classDeclaration()
        whenever(view.containingFile).thenReturn(null)
        invokeProcessor(view)
        assertSame(Dependencies.ALL_FILES, singleOutputDependencies())
    }

    /** サブパッケージを参照しない生成先は宣言元だけを登録する。 */
    @Test
    @Order(17)
    fun localProjectionTracksOnlySource() {
        val source = sourceFile("SampleView.kt")
        val view = classDeclaration(
            andrOrmSubPackages = emptyList(),
            additionalProjectionInterfaces = listOf(DMLInterfaceEnum.SELECT),
        )
        whenever(view.containingFile).thenReturn(source)

        invokeProcessor(view, listOf(packageInfoFile()))

        val dependencies = argumentCaptor<Dependencies>()
        verify(codeGenerator).createNewFile(dependencies.capture(), eq("test"), any(), any())
        assertFalse(dependencies.firstValue.aggregating)
        assertEquals(listOf(source), dependencies.firstValue.originatingFiles)
    }

    /** ログ出力先がなくても、生成したKotlinの宣言と依存関係を維持する。 */
    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = ["   ", "\t"])
    @Order(18)
    fun missingModuleDirectoryStillGeneratesEntity(moduleDir: String?) {
        val options = moduleDir?.let { mapOf("androrm.moduleDir" to it) }.orEmpty()
        whenever(environment.options).thenReturn(options)
        val output = ByteArrayOutputStream()
        whenever(codeGenerator.createNewFile(any(), any(), any(), any())).thenReturn(output)
        val view = classDeclaration()
        val source = sourceFile("SampleView.kt")
        val info = packageInfoFile()
        whenever(view.containingFile).thenReturn(source)

        invokeProcessor(view, listOf(info))

        val dependencies = argumentCaptor<Dependencies>()
        verify(codeGenerator).createNewFile(dependencies.capture(), eq("sample.read"), eq("SampleViewSelect"), eq("kt"))
        assertEquals(listOf(source, info), dependencies.firstValue.originatingFiles)
        val code = output.toString(Charsets.UTF_8)
        assertTrue(code.contains("package sample.read"))
        assertTrue(code.contains("data class SampleViewSelect("))
        assertTrue(code.contains("val name: String"))
        assertTrue(code.contains(") : SelectEntity"))
        verifyNoInteractions(logger)
    }

    /** 同一ラウンドにある別のVIEWと、@Projections内の各生成元を区別する。 */
    @Test
    @Order(19)
    fun groupedProjectionsTrackOnlyTheirOwnSourceAndPackageFiles() {
        val first = sourceFile("SampleView.kt")
        val second = sourceFile("OtherView.kt")
        val info = packageInfoFile()
        val single = classDeclaration()
        val grouped = classDeclaration(
            additionalProjectionInterfaces = listOf(DMLInterfaceEnum.NOT_USE),
            className = "OtherView",
        )
        whenever(single.containingFile).thenReturn(first)
        whenever(grouped.containingFile).thenReturn(second)
        val (projections, other) = grouped.annotations.partition { it.shortName.asString() == "Projection" }
        val container = annotation(
            "Projections",
            Projections::class.qualifiedName!!,
            listOf(valueArgument("value", projections)),
        )
        whenever(grouped.annotations).thenReturn((other + container).asSequence())

        invokeProcessor(single, listOf(info), grouped)

        val inputs = argumentCaptor<Dependencies>()
        verify(codeGenerator).createNewFile(inputs.capture(), eq("sample.read"), eq("SampleViewSelect"), any())
        assertEquals(listOf(first, info), inputs.firstValue.originatingFiles)
        for (pkg in listOf("sample.read", "sample")) {
            val groupedInputs = argumentCaptor<Dependencies>()
            verify(codeGenerator).createNewFile(groupedInputs.capture(), eq(pkg), eq("OtherViewSelect"), any())
            assertTrue(groupedInputs.firstValue.aggregating)
            assertEquals(listOf(second, info), groupedInputs.firstValue.originatingFiles)
        }
        verifyNoMoreInteractions(codeGenerator)
        verify(resolver).getSymbolsWithAnnotation(EntityPackageInfo::class.qualifiedName!!, false)
    }

    /** 次のラウンドに前回のパッケージ指定や生成元を持ち越さない。 */
    @Test
    @Order(20)
    fun nextRoundUsesCurrentPackageInfo() {
        val first = sourceFile("FirstView.kt")
        val second = sourceFile("SecondView.kt")
        val firstView = classDeclaration(className = "FirstView")
        val secondView = classDeclaration(className = "SecondView")
        whenever(firstView.containingFile).thenReturn(first)
        whenever(secondView.containingFile).thenReturn(second)
        val oldInfo = packageInfoFile("first")
        val newInfo = packageInfoFile("second")

        invokeProcessor(firstView, listOf(oldInfo))
        resolver = mock()
        invokeProcessor(secondView, listOf(newInfo))

        val inputs = argumentCaptor<Dependencies>()
        verify(codeGenerator).createNewFile(inputs.capture(), eq("first.read"), eq("FirstViewSelect"), any())
        verify(codeGenerator).createNewFile(inputs.capture(), eq("second.read"), eq("SecondViewSelect"), any())
        assertEquals(listOf(first, oldInfo), inputs.firstValue.originatingFiles)
        assertEquals(listOf(second, newInfo), inputs.secondValue.originatingFiles)
        verifyNoMoreInteractions(codeGenerator)
    }

    /** 配布版は出力先とTRACEを指定しても、正常な生成ではログを出さない。 */
    @Test
    @Order(21)
    fun validDefinitionDoesNotCreateTraceLog(@TempDir directory: Path) {
        requestTrace(directory)
        invokeProcessor(classDeclaration(), listOf(packageInfoFile()))
        verify(codeGenerator).createNewFile(any(), eq("sample.read"), eq("SampleViewSelect"), eq("kt"))
        verifyNoInteractions(logger)
        assertFalse(Files.exists(directory.resolve("build/logs/AndrORM_KSP.log")))
    }

    /** 配布版で定義が不正な場合、コンソールとファイルには修正に必要な診断だけを出す。 */
    @Test
    @Order(22)
    fun invalidDefinitionWritesOnlyTheDiagnostic(@TempDir directory: Path) {
        requestTrace(directory)
        val table = annotation("Table", Table::class.qualifiedName!!)
        invokeProcessor(classDeclaration(extraAnnotations = listOf(table)))

        val expected = "[AndrORM-KSP] ERROR: A VIEW definition cannot have both @Table and @View."
        verifyNoInteractions(codeGenerator)
        verify(logger).error(expected)
        verifyNoMoreInteractions(logger)
        assertEquals(listOf(expected), Files.readAllLines(directory.resolve("build/logs/AndrORM_KSP.log")))
    }

    /** 複数の候補を登録する際、同一パスの別シンボルを重複させない。 */
    @Test
    @Order(23)
    fun tracksEachPackageFilePathOnce() {
        val source = sourceFile("SampleView.kt")
        val view = classDeclaration()
        whenever(view.containingFile).thenReturn(source)
        val first = packageInfoFile()
        val samePath = packageInfoFile()
        val other = packageInfoFile()
        whenever(other.filePath).thenReturn("other/package-info.kt")

        invokeProcessor(view, listOf(first, samePath, other))

        val dependencies = singleOutputDependencies()
        assertTrue(dependencies.aggregating)
        assertEquals(
            listOf(source.filePath, first.filePath, other.filePath),
            dependencies.originatingFiles.map { it.filePath },
        )
    }

    /** 配布版の詳細ログ制限を確認するため、出力先と最大のログレベルを指定する。 */
    private fun requestTrace(directory: Path) {
        whenever(environment.options).thenReturn(
            mapOf("androrm.moduleDir" to directory.toString(), "androrm.ksp.consoleLogLevel" to "TRACE"),
        )
    }

    /** 生成先が一つの場合にKSPへ渡された依存関係を取得する。 */
    private fun singleOutputDependencies(): Dependencies {
        val dependencies = argumentCaptor<Dependencies>()
        verify(codeGenerator).createNewFile(dependencies.capture(), any(), any(), any())
        return dependencies.firstValue
    }

    /** 依存元をパスで識別できるようにする。 */
    private fun sourceFile(path: String): KSFile {
        val file = mock<KSFile>()
        whenever(file.filePath).thenReturn(path)
        return file
    }

    /** 基本パッケージとSELECTの出力先を指定したファイルを作る。 */
    private fun packageInfoFile(basePackage: String = "sample"): KSFile {
        val file = sourceFile("package-info.kt")
        val info = annotation(
            "EntityPackageInfo",
            EntityPackageInfo::class.qualifiedName!!,
            listOf(valueArgument("basePackage", basePackage), valueArgument("selectPackage", "read")),
        )
        whenever(file.annotations).thenReturn(sequenceOf(info))
        return file
    }

    /** PropsProcessor.processを通し、エラーログが出たことを異常系の失敗とする。 */
    private fun assertRejected(classDeclaration: KSClassDeclaration) {
        invokeProcessor(classDeclaration)
        verify(logger, atLeastOnce()).error(any(), anyOrNull())
        verifyNoInteractions(codeGenerator)
    }

    /** モックResolverから対象Viewを返してProcessorを実行する。 */
    private fun invokeProcessor(
        classDeclaration: KSClassDeclaration,
        packageFiles: List<KSFile> = emptyList(),
        grouped: KSClassDeclaration? = null,
    ) {
        whenever(
            resolver.getSymbolsWithAnnotation(
                Projection::class.qualifiedName!!,
                false,
            ),
        ).thenReturn(sequenceOf(classDeclaration))
        whenever(
            resolver.getSymbolsWithAnnotation(
                Projections::class.qualifiedName!!,
                false,
            ),
        ).thenReturn(listOfNotNull(grouped).asSequence())
        whenever(
            resolver.getSymbolsWithAnnotation(EntityPackageInfo::class.qualifiedName!!, false),
        ).thenReturn(packageFiles.asSequence())
        processor.process(resolver)
    }

    /** テスト用VIEW定義クラスを生成する。 */
    private fun classDeclaration(
        properties: List<KSPropertyDeclaration> = listOf(stringProperty("name")),
        extraAnnotations: List<KSAnnotation> = emptyList(),
        projectionProperties: List<KSAnnotation> = listOf(columnProjection()),
        projectionFunctions: List<KSAnnotation> = emptyList(),
        andrOrmSubPackages: List<DMLInterfaceEnum> = listOf(DMLInterfaceEnum.SELECT),
        additionalProjectionInterfaces: List<DMLInterfaceEnum> = emptyList(),
        className: String = "SampleView",
    ): KSClassDeclaration {
        val projectionAnnotations = listOf(
            projectionAnnotation(
                properties = projectionProperties,
                functions = projectionFunctions,
                andrOrmSubPackages = andrOrmSubPackages,
            ),
        ) + additionalProjectionInterfaces.map { interfaceType ->
            projectionAnnotation(
                properties = listOf(columnProjection()),
                andrOrmSubPackages = listOf(interfaceType),
            )
        }
        val marker = KspSymbolMockFactory.classDeclarationOf(
            ViewDefinitionEntity::class.qualifiedName!!,
        )
        val result = KspSymbolMockFactory.classDeclarationOf(
            "test.$className",
            classKind = ClassKind.CLASS,
            declaredProperties = properties,
            allProperties = properties,
            superClasses = listOf(marker),
        )
        val annotations = projectionAnnotations +
                listOf(annotation("View", View::class.qualifiedName!!)) + extraAnnotations
        val packageName = KspSymbolMockFactory.nameOf("test")
        whenever(result.annotations).thenReturn(annotations.asSequence())
        whenever(result.packageName).thenReturn(packageName)
        return result
    }

    /** @Projectionモックを生成する。 */
    private fun projectionAnnotation(
        properties: List<KSAnnotation>,
        functions: List<KSAnnotation> = emptyList(),
        andrOrmSubPackages: List<DMLInterfaceEnum>,
    ): KSAnnotation = annotation(
        "Projection",
        Projection::class.qualifiedName!!,
        listOf(
            valueArgument("entityNameExtend", "Select"),
            valueArgument("properties", properties),
            valueArgument("functions", functions),
            valueArgument("andrOrmSubPackage", andrOrmSubPackages),
            valueArgument("customSubPackage", listOf("")),
        ),
    )

    /** ColumnProjectionモックを生成する。 */
    private fun columnProjection(hideFromSelect: Boolean = false): KSAnnotation = annotation(
        "ColumnProjection",
        ColumnProjection::class.qualifiedName!!,
        listOf(
            valueArgument("property", "name"),
            valueArgument("hideFromSelect", hideFromSelect),
        ),
    )

    /** FunctionProjectionモックを生成する。 */
    private fun functionProjection(): KSAnnotation = annotation(
        "FunctionProjection",
        FunctionProjection::class.qualifiedName!!,
        listOf(
            valueArgument("function", "LENGTH"),
            valueArgument("args", listOf("name")),
            valueArgument("alias", "nameLength"),
            valueArgument("hideFromSelect", false),
            valueArgument("raw", ""),
        ),
    )

    /** KSPアノテーションモックを生成する。 */
    private fun annotation(
        shortName: String,
        qualifiedName: String,
        arguments: List<KSValueArgument> = emptyList(),
    ): KSAnnotation {
        val result = mock<KSAnnotation>()
        val type = mock<KSType>()
        val declaration = mock<KSDeclaration>()
        val typeReference = mock<KSTypeReference>()
        val qualifiedKsName = KspSymbolMockFactory.nameOf(qualifiedName)
        val shortKsName = KspSymbolMockFactory.nameOf(shortName)
        whenever(declaration.qualifiedName).thenReturn(qualifiedKsName)
        whenever(type.declaration).thenReturn(declaration)
        whenever(result.shortName).thenReturn(shortKsName)
        whenever(typeReference.resolve()).thenReturn(type)
        whenever(result.annotationType).thenReturn(typeReference)
        whenever(result.arguments).thenReturn(arguments)
        return result
    }

    /** KSPアノテーション引数モックを生成する。 */
    private fun valueArgument(name: String, value: Any): KSValueArgument =
        KspSymbolMockFactory.valueArgumentOf(name, value)

    /** 正常系の生成処理まで進めるため、KotlinPoetが解決できるString型プロパティを生成する。 */
    private fun stringProperty(propertyName: String): KSPropertyDeclaration {
        val property = mock<KSPropertyDeclaration>()
        val typeReference = mock<KSTypeReference>()
        val type = mock<KSType>()
        val declaration = KspSymbolMockFactory.classDeclarationOf("kotlin.String")
        val propertyKsName = KspSymbolMockFactory.nameOf(propertyName)
        val packageName = KspSymbolMockFactory.nameOf("kotlin")
        whenever(declaration.packageName).thenReturn(packageName)
        whenever(property.simpleName).thenReturn(propertyKsName)
        whenever(property.annotations).thenReturn(emptySequence())
        whenever(type.declaration).thenReturn(declaration)
        whenever(type.isMarkedNullable).thenReturn(false)
        whenever(typeReference.resolve()).thenReturn(type)
        whenever(property.type).thenReturn(typeReference)
        return property
    }
}
