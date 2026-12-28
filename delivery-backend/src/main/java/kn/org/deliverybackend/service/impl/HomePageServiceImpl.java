package kn.org.deliverybackend.service.impl;

import kn.org.deliverybackend.dto.*;
import kn.org.deliverybackend.dto.response.product.ProductResponseDTO;
import kn.org.deliverybackend.entity.Category;
import kn.org.deliverybackend.entity.Product;
import kn.org.deliverybackend.dto.HomeCategorySectionDTO;
import kn.org.deliverybackend.entity.PromotionalBanner;
import kn.org.deliverybackend.enumeration.BannerSlot;
import kn.org.deliverybackend.repository.CategoryRepository;
import kn.org.deliverybackend.repository.ProductRepository;
import kn.org.deliverybackend.repository.PromotionalBannerRepository;
import kn.org.deliverybackend.service.HomePageService;
import kn.org.deliverybackend.mapper.CategoryMapper;
import kn.org.deliverybackend.mapper.ProductMapper;
import kn.org.deliverybackend.mapper.PromotionalBannerMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class HomePageServiceImpl implements HomePageService {

    /** Products shown in each promoted category band on the landing page. */
    private static final int HOME_SECTION_PRODUCT_LIMIT = 5;

    private final PromotionalBannerRepository promotionalBannerRepository;
    private final ProductRepository productRepository;
    private final CategoryRepository categoryRepository;
    private final PromotionalBannerMapper promotionalBannerMapper;
    private final ProductMapper productMapper;
    private final CategoryMapper categoryMapper;

    @Override
    @Transactional(readOnly = true)
    public HomePageResponseDTO getHomePageData() {
        HomePageResponseDTO response = new HomePageResponseDTO();

        // Promotional banners, ready for the storefront to group by slot.
        //
        // findAll() previously shipped every row, including soft-deleted ones
        // and campaigns whose window had closed, so a retired banner kept
        // showing. Filter to what is genuinely live and order within each slot.
        LocalDate today = LocalDate.now();
        List<PromotionalBanner> banners = promotionalBannerRepository.findAll().stream()
                .filter(b -> !Boolean.TRUE.equals(b.getDeleted()))
                .filter(b -> b.getFromDate() == null || !b.getFromDate().isAfter(today))
                .filter(b -> b.getToDate() == null || !b.getToDate().isBefore(today))
                .sorted(Comparator
                        .comparing((PromotionalBanner b) ->
                                b.getSlot() != null ? b.getSlot().name() : BannerSlot.HERO.name())
                        .thenComparing(b -> b.getSortOrder() != null ? b.getSortOrder() : 0))
                .collect(Collectors.toList());
        response.setBanners(banners.stream()
                .map(promotionalBannerMapper::toDTO)
                .collect(Collectors.toList()));

        // Get categories (active only)
        List<Category> allCategories = categoryRepository.findAll();
        // "Shop by category" lists main categories; subcategories are reached through them.
        List<Category> categories = allCategories.stream()
                .filter(Category::getIsActive)
                .filter(c -> c.getParentId() == null)
                // In the order the admin arranged them on "Shop Order", then by name.
                .sorted(CategoryServiceImpl.SHOP_ORDER)
                .collect(Collectors.toList());
        response.setCategories(categoryMapper.toDTOs(categories));

        // Product cards show the category name; resolve it once here rather
        // than one lookup per product (the same enrichment /api/products does).
        Map<Long, Category> categoriesById = new HashMap<>();
        for (Category c : allCategories) {
            if (c.getId() != null) categoriesById.put(c.getId(), c);
        }
        java.util.function.Function<Product, ProductResponseDTO> toCard = product -> {
            ProductResponseDTO dto = productMapper.toResponseDTO(product);
            FlashSalePrices.showTo(dto);   // customers see a running flash sale's price
            // So a card knows the product has a colour to choose and sends the shopper to its page.
            dto.setOptions(ProductOptions.parse(product.getOptionsJson()));
            Category category = product.getCategoryId() == null
                    ? null : categoriesById.get(product.getCategoryId());
            if (category != null) {
                dto.setCategoryName(category.getName());
                // Kept at full price when the category, or anything it sits under, is.
                dto.setCategoryDiscountExcluded(
                        kn.org.deliverybackend.service.CategoryTree.discountExcluded(categoryRepository, category));
            } else {
                dto.setCategoryDiscountExcluded(false);
            }
            return dto;
        };

        // Get popular items (limit to 10)
        List<Product> popularItems = productRepository.findTop10ByOrderByCreatedAtDesc();
        response.setPopularItems(popularItems.stream()
                .map(toCard)
                .collect(Collectors.toList()));

        // Featured: admin-flagged products (limit 9). Fall back to newest 9 so the
        // section isn't empty before any product has been flagged.
        List<Product> featuredItems = productRepository.findTop9ByIsFeaturedTrueOrderByCreatedAtDesc();
        if (featuredItems.isEmpty()) {
            featuredItems = productRepository.findTop9ByOrderByCreatedAtDesc();
        }
        response.setFeaturedItems(featuredItems.stream()
                .map(toCard)
                .collect(Collectors.toList()));

        // New arrivals: admin-flagged products (limit 9). Fall back to newest 9
        // so the section isn't empty before any product has been flagged.
        List<Product> newArrivals = productRepository.findTop9ByIsNewArrivalTrueOrderByCreatedAtDesc();
        if (newArrivals.isEmpty()) {
            newArrivals = productRepository.findTop9ByOrderByCreatedAtDesc();
        }
        response.setNewArrivalItems(newArrivals.stream()
                .map(toCard)
                .collect(Collectors.toList()));

        // Admin-promoted category bands, e.g. "Erezer Pink". Products are bundled
        // in here so the landing page still loads in one request rather than one
        // per section.
        response.setHomeSections(categoryRepository
                .findByShowOnHomeTrueAndIsActiveTrueAndDeletedFalseOrderByHomeSortOrderAscNameAsc()
                .stream()
                .map(category -> toHomeSection(category, toCard))
                // A promoted category with nothing in it would render an empty
                // band, so drop it rather than showing a bare heading.
                .filter(section -> !section.getProducts().isEmpty())
                .collect(Collectors.toList()));

        return response;
    }

    private HomeCategorySectionDTO toHomeSection(Category category,
                                                 java.util.function.Function<Product, ProductResponseDTO> toCard) {
        List<ProductResponseDTO> products = productRepository.findByCategoryIdIn(
                        kn.org.deliverybackend.service.CategoryTree.family(categoryRepository, category.getId())).stream()
                .filter(pr -> !Boolean.TRUE.equals(pr.getDeleted()))
                .filter(pr -> !Boolean.FALSE.equals(pr.getIsAvailable()))
                .limit(HOME_SECTION_PRODUCT_LIMIT)
                .map(toCard)
                .collect(Collectors.toList());

        return HomeCategorySectionDTO.builder()
                .categoryId(category.getId())
                .name(category.getName())
                .slug(category.getSlug())
                .imageUrl(category.getImageUrl())
                .sortOrder(category.getHomeSortOrder() != null ? category.getHomeSortOrder() : 0)
                .products(products)
                .build();
    }
}
