package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.enumeration.StockDisplay;
import jakarta.persistence.EntityManager;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import kn.org.deliverybackend.dto.request.product.ProductBrowseFilter;
import kn.org.deliverybackend.dto.request.product.ProductRequestDTO;
import kn.org.deliverybackend.dto.response.product.ProductFacetsDTO;
import kn.org.deliverybackend.dto.response.product.ProductResponseDTO;
import kn.org.deliverybackend.entity.Inventory;
import kn.org.deliverybackend.entity.Product;

import kn.org.deliverybackend.mapper.ProductMapper;
import kn.org.deliverybackend.repository.CategoryRepository;
import kn.org.deliverybackend.repository.InventoryRepository;
import kn.org.deliverybackend.repository.ProductRepository;
import kn.org.deliverybackend.service.FileStorageService;
import kn.org.deliverybackend.service.InventoryService;
import kn.org.deliverybackend.service.ProductPricing;
import kn.org.deliverybackend.service.ProductService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import kn.org.deliverybackend.exception.ResourceNotFoundException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import kn.org.deliverybackend.service.CategoryTree;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class ProductServiceImpl implements ProductService {

    /** Largest page the shop list will serve, whatever is asked for. */
    private static final int MAX_BROWSE_PAGE_SIZE = 60;

    private final ProductRepository productRepository;
    private final ProductMapper productMapper;
    private final FileStorageService fileStorageService;
    private final InventoryService inventoryService;
    private final InventoryRepository inventoryRepository;
    private final CategoryRepository categoryRepository;
    private final EntityManager entityManager;
    private final kn.org.deliverybackend.repository.VariantRepository variantRepository;
    private final SizeChartLibraryService sizeCharts;

    @Override
    public List<ProductResponseDTO> searchProducts(String name) {
        return productRepository.findByNameContainingIgnoreCase(name).stream()
                .map(this::toEnrichedResponseDTO)
                .collect(Collectors.toList());
    }

    @Override
    public List<ProductResponseDTO> getProductsByCategory(Long categoryId) {
        return productRepository.findByCategoryIdIn(CategoryTree.family(categoryRepository, categoryId)).stream()
                .map(this::toEnrichedResponseDTO)
                .collect(Collectors.toList());
    }

    @Override
    public List<ProductResponseDTO> getAllProducts() {
        return productRepository.findAll().stream()
                .map(this::toEnrichedResponseDTO)
                .collect(Collectors.toList());
    }

    @Override
    public Page<ProductResponseDTO> getProductsPaged(int page, int size) {
        return productRepository.findAll(PageRequest.of(page, size, Sort.by("id").descending()))
                .map(this::toEnrichedResponseDTO);
    }

    // ── shop list ───────────────────────────────────────────────────────────

    @Override
    @Transactional(readOnly = true)
    public Page<ProductResponseDTO> browse(ProductBrowseFilter filter, String sort, int page, int size) {
        Specification<Product> spec = (root, query, cb) -> {
            // Order only the page query. Spring reuses this for the count
            // query, which must stay unordered.
            if (query != null && !Long.class.equals(query.getResultType()) && !long.class.equals(query.getResultType())) {
                query.orderBy(browseOrder(root, cb, sort));
            }
            return cb.and(browsePredicates(root, cb, filter).toArray(Predicate[]::new));
        };
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_BROWSE_PAGE_SIZE));
        return productRepository.findAll(spec, request).map(this::toEnrichedResponseDTO);
    }

    @Override
    @Transactional(readOnly = true)
    public ProductFacetsDTO facets(String q, Long categoryId) {
        ProductBrowseFilter scope = new ProductBrowseFilter(q, categoryId, null, null, null);
        return new ProductFacetsDTO(distinctValues("gender", scope), distinctValues("brand", scope),
                highestShownPrice(scope));
    }

    @Override
    @Transactional(readOnly = true)
    public Page<ProductResponseDTO> adminSearch(String q, Long categoryId, int page, int size) {
        Specification<Product> spec = (root, query, cb) -> {
            List<Predicate> where = new ArrayList<>();
            where.add(cb.isFalse(cb.coalesce(root.<Boolean>get("deleted"), Boolean.FALSE)));
            String text = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
            if (!text.isEmpty()) {
                String pattern = likePattern(text);
                // Products whose category's name matches, e.g. "hood" finds everything in Hoodies.
                jakarta.persistence.criteria.Subquery<Long> byCategory = query.subquery(Long.class);
                Root<kn.org.deliverybackend.entity.Category> category =
                        byCategory.from(kn.org.deliverybackend.entity.Category.class);
                byCategory.select(category.get("id")).where(cb.like(cb.lower(category.get("name")), pattern, '\\'));
                where.add(cb.or(
                        cb.like(cb.lower(root.get("name")), pattern, '\\'),
                        cb.like(cb.lower(root.get("sku")), pattern, '\\'),
                        cb.like(cb.lower(root.get("productCode")), pattern, '\\'),
                        cb.like(cb.lower(root.get("brand")), pattern, '\\'),
                        root.get("categoryId").in(byCategory)));
            }
            // A main category shows what is in its subcategories too.
            if (categoryId != null) where.add(root.get("categoryId").in(CategoryTree.family(categoryRepository, categoryId)));
            return cb.and(where.toArray(Predicate[]::new));
        };
        PageRequest request = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_BROWSE_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "id"));
        Page<ProductResponseDTO> found = productRepository.findAll(spec, request).map(this::toEnrichedResponseDTO);
        addSizeStock(found.getContent());
        return found;
    }

    /** Each row's sizes with their stock, S before M before L, read for the whole page at once. */
    private void addSizeStock(List<ProductResponseDTO> rows) {
        if (rows.isEmpty()) return;
        Map<Long, List<kn.org.deliverybackend.dto.response.product.StockResponseDTO.SizeStock>> byProduct = new java.util.HashMap<>();
        Map<Long, List<kn.org.deliverybackend.dto.variant.ProductOptionDTO>> optionsOf = new java.util.HashMap<>();
        for (ProductResponseDTO row : rows) optionsOf.put(row.getId(), row.getOptions() == null ? List.of() : row.getOptions());
        // Which place each variant's combination has in its product's list: all of Black, then all of White.
        Map<Long, Integer> combinationRank = new java.util.HashMap<>();
        for (var v : variantRepository.findLiveByProductIds(rows.stream().map(ProductResponseDTO::getId).toList())) {
            var options = optionsOf.getOrDefault(v.getProductId(), List.of());
            int rank = ProductOptions.combinations(options).indexOf(v.getOptionKey());
            combinationRank.put(v.getId(), rank < 0 ? Integer.MAX_VALUE : rank);
            byProduct.computeIfAbsent(v.getProductId(), k -> new ArrayList<>())
                    .add(new kn.org.deliverybackend.dto.response.product.StockResponseDTO.SizeStock(
                            v.getId(), v.getSize() == null ? "One size" : v.getSize(),
                            v.getStockQuantity() == null ? 0 : v.getStockQuantity(),
                            v.getFit(), kn.org.deliverybackend.enumeration.Fit.labelOf(v.getFit()),
                            ProductOptions.label(options, v.getOptionKey())));
        }
        List<String> order = List.of("XS", "S", "M", "L", "XL", "XXL", "XXXL");
        for (ProductResponseDTO row : rows) {
            var sizes = byProduct.get(row.getId());
            if (sizes == null) continue;
            // Drop Shoulder's sizes, then Regular Fit's.
            sizes.sort(java.util.Comparator
                    .comparingInt((kn.org.deliverybackend.dto.response.product.StockResponseDTO.SizeStock s) ->
                            combinationRank.getOrDefault(s.getVariantId(), Integer.MAX_VALUE))
                    .thenComparingInt(s -> kn.org.deliverybackend.enumeration.Fit.rank(s.getFit()))
                    .thenComparingInt(s -> {
                        int i = s.getSize() == null ? -1 : order.indexOf(s.getSize().trim().toUpperCase());
                        return i < 0 ? order.size() : i;
                    }));
            row.setSizeStock(sizes);
        }
    }

    /** Never deleted products; search in name, brand or description; then each filter that is set. */
    private List<Predicate> browsePredicates(Root<Product> root, CriteriaBuilder cb, ProductBrowseFilter f) {
        List<Predicate> where = new ArrayList<>();
        where.add(cb.isFalse(cb.coalesce(root.<Boolean>get("deleted"), Boolean.FALSE)));
        String q = f.q() == null ? "" : f.q().trim().toLowerCase(Locale.ROOT);
        if (!q.isEmpty()) {
            String pattern = likePattern(q);
            // The product code too: the admin product pickers use this search, and a
            // customer who knows a code (say from a tag) can find the product.
            where.add(cb.or(
                    cb.like(cb.lower(root.get("name")), pattern, '\\'),
                    cb.like(cb.lower(root.get("brand")), pattern, '\\'),
                    cb.like(cb.lower(root.get("description")), pattern, '\\'),
                    cb.like(cb.lower(root.get("productCode")), pattern, '\\')));
        }
        // A main category shows what is in its subcategories too.
        if (f.categoryId() != null) where.add(root.get("categoryId").in(CategoryTree.family(categoryRepository, f.categoryId())));
        if (f.gender() != null && !f.gender().isBlank()) where.add(cb.equal(root.get("gender"), f.gender().trim()));
        if (f.brand() != null && !f.brand().isBlank()) where.add(cb.equal(root.get("brand"), f.brand().trim()));
        if (f.maxPrice() != null) where.add(cb.le(shownPrice(root, cb), f.maxPrice()));
        return where;
    }

    /**
     * The shop's own order, or by the price customers see.
     *
     * <p>The shop's own order: the products the admin ranked on "Shop Order",
     * first to last, then everything else, featured first and then newest. A
     * ranked product with nothing in stock gives up its place and is sorted with
     * "everything else" until it is back, so the top of the shop is never a row
     * of sold-out products.
     *
     * <p>Always ends with the id, so a page never repeats or skips a product.
     */
    private static List<jakarta.persistence.criteria.Order> browseOrder(Root<Product> root, CriteriaBuilder cb, String sort) {
        List<jakarta.persistence.criteria.Order> order = new ArrayList<>();
        switch (sort == null ? "featured" : sort) {
            case "price-asc" -> {
                order.add(cb.asc(shownPrice(root, cb)));
                order.add(cb.asc(root.get("id")));
            }
            case "price-desc" -> {
                order.add(cb.desc(shownPrice(root, cb)));
                order.add(cb.asc(root.get("id")));
            }
            default -> {
                Predicate holdsItsPlace = cb.and(cb.isNotNull(root.get("shopRank")), cb.gt(root.<Integer>get("stockQuantity"), 0));
                order.add(cb.asc(cb.<Integer>selectCase().when(holdsItsPlace, root.<Integer>get("shopRank")).otherwise(Integer.MAX_VALUE)));
                order.add(cb.desc(cb.coalesce(root.<Boolean>get("isFeatured"), Boolean.FALSE)));
                order.add(cb.desc(root.get("id")));
            }
        }
        return order;
    }

    /** The price customers see: the sale price when there is one. */
    private static Expression<BigDecimal> shownPrice(Root<Product> root, CriteriaBuilder cb) {
        return cb.coalesce(root.<BigDecimal>get("discountPrice"), root.<BigDecimal>get("price"));
    }

    /** "%text%", with the search's own % and _ taken literally. */
    private static String likePattern(String text) {
        return "%" + text.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private List<String> distinctValues(String field, ProductBrowseFilter scope) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<String> query = cb.createQuery(String.class);
        Root<Product> root = query.from(Product.class);
        Expression<String> value = root.get(field);
        List<Predicate> where = browsePredicates(root, cb, scope);
        where.add(cb.isNotNull(value));
        where.add(cb.notEqual(cb.trim(value), ""));
        query.select(value).distinct(true).where(where.toArray(Predicate[]::new)).orderBy(cb.asc(value));
        return entityManager.createQuery(query).getResultList();
    }

    private BigDecimal highestShownPrice(ProductBrowseFilter scope) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<BigDecimal> query = cb.createQuery(BigDecimal.class);
        Root<Product> root = query.from(Product.class);
        query.select(cb.max(shownPrice(root, cb))).where(browsePredicates(root, cb, scope).toArray(Predicate[]::new));
        return entityManager.createQuery(query).getSingleResult();
    }

    // ── single products ─────────────────────────────────────────────────────

    @Override
    public ProductResponseDTO getProductById(Long id) {
        return productRepository.findById(id)
                .map(this::toEnrichedResponseDTO)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));
    }

    @Override
    public List<ProductResponseDTO> getProductsByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return List.of();
        // Resolve to entities, then re-emit in the caller's order, skipping missing ids.
        Map<Long, Product> byId = productRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(Product::getId, p -> p));
        return ids.stream()
                .map(byId::get)
                .filter(java.util.Objects::nonNull)
                .map(this::toEnrichedResponseDTO)
                .collect(Collectors.toList());
    }

    @Override
    public ProductResponseDTO createProduct(ProductRequestDTO productRequestDTO, MultipartFile image) {
        Product product = productMapper.toEntity(productRequestDTO);
        // A chart the form names has to exist; 0 and nothing both mean "none of its own".
        product.setSizeChartId(sizeCharts.checked(productRequestDTO.getSizeChartId()));

        if (image != null && !image.isEmpty()) {
            String imageUrl = fileStorageService.uploadFile(image);
            product.setImageUrl(imageUrl);
        }

        calculateAndSetDiscountPrice(product, productRequestDTO);
        if (productRequestDTO.getLowStockThreshold() != null) {
            product.setLowStockThreshold(productRequestDTO.getLowStockThreshold());
        }
        Product saved = productRepository.save(product);

        // Auto-create inventory row for the new product (starts at 0 stock)
        Inventory inventory = new Inventory();
        inventory.setProductId(saved.getId());
        inventory.setStockQuantity(0);
        inventory.setUnit(productRequestDTO.getUnit());
        inventoryRepository.save(inventory);

        ProductResponseDTO made = toEnrichedResponseDTO(saved);
        sizeCharts.setOwnFitCharts(made.getId(), fitChartsOf(productRequestDTO));
        // Read again, so the answer carries the fit charts just saved.
        return made.getId() == null ? made : productRepository.findById(made.getId()).map(this::toEnrichedResponseDTO).orElse(made);
    }

    @Override
    public ProductResponseDTO updateProduct(Long id, ProductRequestDTO productRequestDTO, MultipartFile image) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found with id: " + id));

        if (image != null && !image.isEmpty()) {
            String imageUrl = fileStorageService.uploadFile(image);
            product.setImageUrl(imageUrl);
        }

        product.setCategoryId(productRequestDTO.getCategoryId());
        product.setName(productRequestDTO.getName());
        product.setProductCode(productRequestDTO.getProductCode());
        product.setDescription(productRequestDTO.getDescription());
        product.setPrice(productRequestDTO.getPrice());
        calculateAndSetDiscountPrice(product, productRequestDTO);
        product.setShopId(productRequestDTO.getShopId());
        if (productRequestDTO.getImageUrl() != null && !productRequestDTO.getImageUrl().isBlank()) {
            product.setImageUrl(productRequestDTO.getImageUrl());
        }
        product.setIsAvailable(productRequestDTO.getIsAvailable());
        // Home-section flags (null leaves the existing value untouched).
        if (productRequestDTO.getIsNewArrival() != null) product.setIsNewArrival(productRequestDTO.getIsNewArrival());
        if (productRequestDTO.getIsFeatured() != null)   product.setIsFeatured(productRequestDTO.getIsFeatured());
        if (productRequestDTO.getUnit() != null) product.setUnit(productRequestDTO.getUnit());
        if (productRequestDTO.getLowStockThreshold() != null) {
            product.setLowStockThreshold(productRequestDTO.getLowStockThreshold());
        }
        // Clothing attributes (null leaves the existing value untouched).
        if (productRequestDTO.getBrand() != null)            product.setBrand(productRequestDTO.getBrand());
        if (productRequestDTO.getGender() != null)           product.setGender(productRequestDTO.getGender());
        if (productRequestDTO.getMaterial() != null)         product.setMaterial(productRequestDTO.getMaterial());
        if (productRequestDTO.getCareInstructions() != null) product.setCareInstructions(productRequestDTO.getCareInstructions());

        // Custom sizing (null leaves the existing value untouched).
        if (productRequestDTO.getCustomSizeEnabled() != null)   product.setCustomSizeEnabled(productRequestDTO.getCustomSizeEnabled());
        if (productRequestDTO.getCustomSizeSurcharge() != null) product.setCustomSizeSurcharge(productRequestDTO.getCustomSizeSurcharge());
        if (productRequestDTO.getCustomSizeNote() != null)      product.setCustomSizeNote(productRequestDTO.getCustomSizeNote());

        // Exclude from automatic discounts (null leaves the existing value untouched).
        if (productRequestDTO.getDiscountExcluded() != null) {
            product.setDiscountExcluded(productRequestDTO.getDiscountExcluded());
        }
        // Stock on the product page (null leaves the existing value untouched).
        if (productRequestDTO.getStockDisplay() != null) {
            product.setStockDisplay(productRequestDTO.getStockDisplay());
        }
        // Size charts (null leaves the existing choice untouched; 0 takes it away).
        if (productRequestDTO.getSizeChartId() != null) {
            product.setSizeChartId(sizeCharts.checked(productRequestDTO.getSizeChartId()));
        }
        Product saved = productRepository.save(product);
        sizeCharts.setOwnFitCharts(saved.getId(), fitChartsOf(productRequestDTO));
        return toEnrichedResponseDTO(saved);
    }

    /** The fit charts a form sends: the map, with an older form's Regular Fit chart folded in. Null when it names none. */
    private static java.util.Map<String, Long> fitChartsOf(ProductRequestDTO request) {
        java.util.Map<String, Long> charts = request.getFitSizeChartIds() == null
                ? new java.util.LinkedHashMap<>() : new java.util.LinkedHashMap<>(request.getFitSizeChartIds());
        if (request.getRegularFitSizeChartId() != null) charts.putIfAbsent("REGULAR_FIT", request.getRegularFitSizeChartId());
        return charts.isEmpty() ? null : charts;
    }

    private ProductResponseDTO toEnrichedResponseDTO(Product product) {
        ProductResponseDTO dto = productMapper.toResponseDTO(product);
        dto.setStockStatus(inventoryService.computeStatus(product));
        dto.setSku(product.getSku());
        dto.setUnit(product.getUnit());
        // Enrich with the category's name and its discount exclusion, so a
        // storefront card knows the product is at full price without having to
        // fetch the category separately.
        dto.setCategoryDiscountExcluded(false);
        dto.setOptions(ProductOptions.parse(product.getOptionsJson()));
        dto.setSizeChartId(product.getSizeChartId());
        java.util.Map<String, Long> ownFitCharts = sizeCharts.ownFitCharts(product.getId());
        dto.setFitSizeChartIds(ownFitCharts);
        dto.setRegularFitSizeChartId(ownFitCharts.get("REGULAR_FIT"));
        dto.setEffectiveSizeChartId(sizeCharts.effectiveFor(product));
        java.util.Map<String, Long> effectiveFitCharts = sizeCharts.effectiveFitCharts(product);
        dto.setEffectiveFitSizeChartIds(effectiveFitCharts);
        dto.setEffectiveRegularFitSizeChartId(effectiveFitCharts.get("REGULAR_FIT"));
        dto.setShowStockQuantity(StockDisplay.showsQuantity(product.getStockDisplay(), null));
        if (product.getCategoryId() != null) {
            categoryRepository.findById(product.getCategoryId()).ifPresent(cat -> {
                dto.setCategoryName(cat.getName());
                // A subcategory follows its parent in each of these unless it sets its own.
                dto.setCategoryDiscountExcluded(CategoryTree.discountExcluded(categoryRepository, cat));
                dto.setShowStockQuantity(StockDisplay.showsQuantity(product.getStockDisplay(),
                        CategoryTree.showStockQuantity(categoryRepository, cat)));
                dto.setCategoryShippingCharge(CategoryTree.shippingCharge(categoryRepository, cat));
                dto.setCategoryPayCod(CategoryTree.payment(categoryRepository, cat, "CASH"));
                dto.setCategoryPayBkash(CategoryTree.payment(categoryRepository, cat, "BKASH"));
                dto.setCategoryPayCard(CategoryTree.payment(categoryRepository, cat, "CARD"));
            });
        }
        java.util.List<String> blocked = new java.util.ArrayList<>();
        if (Boolean.FALSE.equals(product.getPayCod() != null ? product.getPayCod() : dto.getCategoryPayCod())) blocked.add("CASH");
        if (Boolean.FALSE.equals(product.getPayBkash() != null ? product.getPayBkash() : dto.getCategoryPayBkash())) blocked.add("BKASH");
        if (Boolean.FALSE.equals(product.getPayCard() != null ? product.getPayCard() : dto.getCategoryPayCard())) blocked.add("CARD");
        dto.setBlockedPaymentMethods(blocked);
        FlashSalePrices.showTo(dto);   // customers see a running flash sale's price
        return dto;
    }

    private void calculateAndSetDiscountPrice(Product product, ProductRequestDTO dto) {
        product.setDiscountPrice(dto.requestedSalePrice());
        // Remembered so the sale can come off each fit's own price the way it was typed.
        product.setSaleByAmount(dto.getDiscountAmount() != null && dto.getDiscountAmount().signum() > 0);
    }

    @Override
    public ProductResponseDTO setFeatured(Long id, boolean value) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + id));
        product.setIsFeatured(value);
        return toEnrichedResponseDTO(productRepository.save(product));
    }

    @Override
    public ProductResponseDTO setStockDisplay(Long id, StockDisplay value) {
        Product product = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + id));
        product.setStockDisplay(value);
        return toEnrichedResponseDTO(productRepository.save(product));
    }

    @Override
    public void deleteProduct(Long id) {
        productRepository.deleteById(id);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProductResponseDTO> getRelatedProducts(Long id, int limit) {
        int capped = Math.min(Math.max(limit, 1), 20);
        Product anchor = productRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Product not found: " + id));
        if (anchor.getCategoryId() == null) {
            return List.of();
        }
        return productRepository.findRelated(
                        anchor.getCategoryId(), id, PageRequest.of(0, capped))
                .stream()
                .map(this::toEnrichedResponseDTO)
                .collect(Collectors.toList());
    }
}
